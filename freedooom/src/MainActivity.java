package com.freedooom.tv;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.*;
import android.webkit.*;
import android.widget.FrameLayout;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;
import android.util.Log;

public class MainActivity extends Activity {
    private static final String TAG = "Freedooom";
    private static final List<String> AUTO_PRIORITY = Arrays.asList(
        "7Movies", "Catflix", "Sinya", "7Shows", "Watched", "4Movie", "TaroFlix", "Meowly", "Cno"
    );
    private boolean fromDirectory;
    private boolean siteUiActive;
    private boolean navInFlight;
    private boolean sniffedNativeActive;
    private boolean preferWebPlayer;
    private long lastRepeatMs;
    private long currentResumeMs;
    private String currentMovieId = "";
    private String currentTmdbId = "";
    private String currentMovieTitle = "";
    private String currentSiteName = "";
    private String currentSiteUrl = "";
    private String currentWebUserAgent = "";
    private String preferredLanguage = "Original";
    private int activeStreamIndex = 0;
    private int autoFallbackCount = 0;
    private final List<String> fallbackQueue = new ArrayList<>();
    private final List<StreamSniffer.StreamInfo> sniffedStreams = new CopyOnWriteArrayList<>();
    private final List<StreamSniffer.SubtitleTrack> sniffedSubs = new CopyOnWriteArrayList<>();
    private final Set<String> triedStreams = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final Set<String> seenSubUrls = Collections.newSetFromMap(new ConcurrentHashMap<>());
    private final ExecutorService snifferExec = Executors.newFixedThreadPool(2);
    private final Runnable hoverKeepAlive = new Runnable() {
        @Override public void run() {
            if (player != null && nativePlayer == null && pointer != null && siteUiActive) {
                pointer.keepHoverAwake(full != null ? full : player);
                player.postDelayed(this, 1100L);
            }
        }
    };
    private final Runnable mediaPoll = new Runnable() {
        @Override public void run() {
            WebView p = player;
            if (p == null || nativePlayer != null || preferWebPlayer) return;
            drainWebMedia(p);
            p.postDelayed(this, 1100L);
        }
    };
    private AutoStreamPicker autoPicker;
    private SitePointer pointer;
    private String remoteScript;
    private PlayerControls controls;
    private NativePlayer nativePlayer;
    private JSONArray direct, providers;
    private SharedPreferences progress;
    FrameLayout root;
    WebView library, player;
    View full;
    WebChromeClient.CustomViewCallback callback;

    public void onCreate(Bundle b) {
        super.onCreate(b);
        progress=getSharedPreferences("playback",MODE_PRIVATE);
        preferredLanguage=progress.getString("preferredLanguage","Original");
        try(InputStream in=getAssets().open("site.js");java.util.Scanner scanner=new java.util.Scanner(in,"UTF-8")){
            remoteScript=scanner.useDelimiter("\\A").next();
        }catch(IOException e){throw new IllegalStateException(e);}
        try {
            direct=readList("direct.json");
            providers=readList("providers.json");
            for(int i=0;i<providers.length();i++){
                JSONObject entry=providers.getJSONObject(i);
                String adapter=MovieSources.adapter(entry.getString("url"));
                if(!adapter.isEmpty())entry.put("adapter",adapter);
            }
        } catch(IOException | org.json.JSONException e){throw new IllegalStateException(e);}
        root = new FrameLayout(this);
        setContentView(root);
        library = browser();
        library.setWebViewClient(new WebViewClient() {
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if(!r.isForMainFrame())return true;
                String url = r.getUrl().toString();
                if (url.startsWith("freedooom://watch?")){
                    android.net.Uri uri=r.getUrl();
                    String site=uri.getQueryParameter("site");
                    String id=uri.getQueryParameter("id");
                    String title=uri.getQueryParameter("title");
                    String secs=uri.getQueryParameter("seconds");
                    currentTmdbId=id!=null?id:"";
                    currentMovieId=id!=null?"tmdb:"+id:"";
                    currentMovieTitle=title!=null?title:"";
                    currentResumeMs=secs!=null && secs.matches("[0-9]{1,6}")?Long.parseLong(secs)*1000L:0L;
                    autoFallbackCount=0;
                    if("Auto".equalsIgnoreCase(site)){
                        currentSiteName="Auto";
                        List<String> probeSites=buildSiteList(null);
                        buildFallbackQueue(null);
                        startAutoBestPicker(probeSites);
                    }else{
                        String target=MovieSources.watchUrl(site,id,title);
                        if(MovieSources.allowed(target)){
                            currentSiteName=site!=null?site:"";
                            currentSiteUrl=target;
                            buildFallbackQueue(site);
                            List<String> probeSites=buildSiteList(site);
                            startAutoBestPicker(probeSites);
                        }else{
                            library.evaluateJavascript("restoreSource(true)",null);
                        }
                    }
                }
                else if(url.startsWith("freedooom://pref?")){
                    String lang=r.getUrl().getQueryParameter("lang");
                    if(lang!=null && lang.length()<=24){
                        preferredLanguage=lang;
                        progress.edit().putString("preferredLanguage",lang).apply();
                    }
                }
                else if(url.startsWith("freedooom://native/"))playNative(r.getUrl());
                else if(url.startsWith("freedooom://provider/"))browseProvider(r.getUrl().getLastPathSegment());
                else if ("freedooom://exit".equals(url)) finish();
                return true;
            }
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                android.net.Uri uri = r.getUrl();
                if (!uri.toString().startsWith(MovieSources.HOME)) return null;
                String path = uri.getPath().substring(1);
                try {
                    if (path.isEmpty()) return asset("index.html","text/html");
                    if (path.matches("art/[0-9]+(poster|background).jpg")) return asset(path,"image/jpeg");
                    if (path.equals("catalog.json")) return asset(path,"application/json");
                    if (path.equals("direct.json")) return asset(path,"application/json");
                    if (path.equals("providers")) return text(providers.toString());
                    if (path.equals("progress")) return text(progress.getString("positions","{}"));
                    if (path.equals("pref")) return text(preferredLanguage);
                    if (path.equals("manrope.woff2")) return asset(path,"font/woff2");
                    if (path.matches("tmdb[.](latest|trending)([/&]skip=[0-9]+)?[.]json"))
                        return text(MovieSources.catalog(path));
                    if (path.equals("releases")) return text(MovieSources.releases(
                            uri.getQueryParameter("language"),uri.getQueryParameter("year")));
                    if (path.equals("sites")) return text(new JSONArray(MovieSources.directory()).toString());
                } catch (IOException ignored) {}
                return text("");
            }
        });
        library.loadUrl(MovieSources.HOME);
    }
    private JSONArray readList(String name) throws IOException,org.json.JSONException {
        try(InputStream in=getAssets().open(name);java.util.Scanner scanner=new java.util.Scanner(in,"UTF-8")){
            return new JSONArray(scanner.useDelimiter("\\A").next());
        }
    }
    WebResourceResponse asset(String path,String type) throws IOException {
        return new WebResourceResponse(type,null,getAssets().open(path));
    }
    WebResourceResponse text(String value) {
        return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
    }
    WebView browser() {
        WebView v = new WebView(this);
        v.setBackgroundColor(0xff090e14);
        v.getSettings().setJavaScriptEnabled(true);
        v.getSettings().setDomStorageEnabled(true);
        v.getSettings().setAllowFileAccess(false);
        v.getSettings().setAllowContentAccess(false);
        v.getSettings().setMediaPlaybackRequiresUserGesture(false);
        root.addView(v);
        v.requestFocus();
        return v;
    }
    private void playNative(android.net.Uri uri){
        // The catalog may request an ID, never a stream URL or player credentials.
        String id=uri.getLastPathSegment();
        String seconds=uri.getQueryParameter("seconds");
        long resume=seconds!=null && seconds.matches("[0-9]{1,6}")?Long.parseLong(seconds)*1000L:0;
        for(int i=0;i<direct.length();i++){
            JSONObject movie=direct.optJSONObject(i);
            if(!movie.optString("id").equals(id))continue;
            stopPlayer();
            library.setVisibility(View.GONE);
            controls=new PlayerControls(this,movie.optString("name"),command->nativePlayer.control(command));
            nativePlayer=new NativePlayer(this,controls,movie,resume,Collections.emptyMap(),preferredLanguage,Collections.emptyList());
            root.addView(nativePlayer);
            root.addView(controls);
            nativePlayer.start();
            return;
        }
    }
    private List<String> buildSiteList(String firstSite){
        List<String> out=new ArrayList<>();
        List<String> available=MovieSources.directory();
        if(firstSite!=null && !firstSite.isEmpty() && available.contains(firstSite))out.add(firstSite);
        for(String s:AUTO_PRIORITY)if(available.contains(s) && !out.contains(s))out.add(s);
        for(String s:available)if(!out.contains(s))out.add(s);
        return out;
    }
    private void buildFallbackQueue(String startSite){
        fallbackQueue.clear();
        List<String> all=buildSiteList(null);
        for(String s:all)if(startSite==null || !s.equals(startSite))fallbackQueue.add(s);
    }
    private void startAutoBestPicker(List<String> sites){
        stopPlayer();
        fromDirectory=false;
        library.setVisibility(View.GONE);
        AutoStreamPicker picker=new AutoStreamPicker(
            this, root, remoteScript, currentTmdbId, currentMovieTitle, preferredLanguage, sites,
            new AutoStreamPicker.Callback() {
                @Override public void onPicked(List<StreamSniffer.StreamInfo> streams, List<StreamSniffer.SubtitleTrack> subs) {
                    if (autoPicker == null) return;
                    autoPicker = null;
                    if (streams.isEmpty()) {
                        String fallbackSite = sites.isEmpty() ? "Catflix" : sites.get(0);
                        openSite(MovieSources.watchUrl(fallbackSite, currentTmdbId, currentMovieTitle), false, false);
                        return;
                    }
                    sniffedStreams.clear();
                    sniffedStreams.addAll(streams);
                    sniffedSubs.clear();
                    sniffedSubs.addAll(subs);
                    activeStreamIndex = 0;
                    StreamSniffer.StreamInfo winner = sniffedStreams.get(0);
                    if (!winner.siteName.isEmpty()) currentSiteName = winner.siteName;
                    if (!winner.pageUrl.isEmpty()) currentSiteUrl = winner.pageUrl;
                    fallbackQueue.remove(currentSiteName);
                    startNativeFromSniffed(winner);
                }
                @Override public void onFallback(String siteName, String siteUrl) {
                    if (autoPicker == null) return;
                    autoPicker = null;
                    if (siteUrl != null && MovieSources.allowed(siteUrl)) {
                        currentSiteName = siteName;
                        currentSiteUrl = siteUrl;
                        openSite(siteUrl, false, false);
                    } else {
                        library.setVisibility(View.VISIBLE);
                        library.requestFocus();
                        library.evaluateJavascript("restoreSource(true)", null);
                    }
                }
            }
        );
        autoPicker=picker;
        picker.start();
    }
    private boolean advanceSiteFallback(String reason){
        if(fromDirectory || currentTmdbId.isEmpty() || fallbackQueue.isEmpty() || autoFallbackCount>=4)return false;
        while(!fallbackQueue.isEmpty()){
            String nextSite=fallbackQueue.remove(0);
            String nextUrl=MovieSources.watchUrl(nextSite,currentTmdbId,currentMovieTitle);
            if(!MovieSources.allowed(nextUrl))continue;
            autoFallbackCount++;
            String prev=currentSiteName;
            currentSiteName=nextSite;
            currentSiteUrl=nextUrl;
            android.widget.Toast.makeText(this,(prev.isEmpty()?"Site":prev)+" "+reason+" · Switching to "+nextSite,android.widget.Toast.LENGTH_SHORT).show();
            openSite(nextUrl,false,false);
            return true;
        }
        return false;
    }
    private JSONArray buildSourceLabels(){
        JSONArray arr=new JSONArray();
        for(int i=0;i<sniffedStreams.size();i++){
            StreamSniffer.StreamInfo s=sniffedStreams.get(i);
            String base=s.displayBadge(preferredLanguage);
            if(base.isEmpty())base=(currentSiteName.isEmpty()?"Stream":currentSiteName)+" · "+s.qualityLabel();
            arr.put(base+(sniffedStreams.size()>1?" (#"+(i+1)+")":""));
        }
        arr.put("Website player (switch server / Music)");
        arr.put("Try next website");
        return arr;
    }
    private void refreshSourcesInNative(){
        if(nativePlayer!=null && sniffedNativeActive){
            nativePlayer.setSources(buildSourceLabels(),activeStreamIndex);
        }
    }
    void selectSource(int index){
        if(!sniffedNativeActive)return;
        int streamCount=sniffedStreams.size();
        if(index>=0 && index<streamCount){
            if(index==activeStreamIndex)return;
            long pos=nativePlayer!=null?nativePlayer.currentPositionMs():currentResumeMs;
            currentResumeMs=pos;
            activeStreamIndex=index;
            StreamSniffer.StreamInfo chosen=sniffedStreams.get(index);
            if(!chosen.siteName.isEmpty())currentSiteName=chosen.siteName;
            if(!chosen.pageUrl.isEmpty())currentSiteUrl=chosen.pageUrl;
            if(controls!=null){controls.dispose();root.removeView(controls);controls=null;}
            if(nativePlayer!=null){NativePlayer old=nativePlayer;nativePlayer=null;root.removeView(old);old.release();}
            startNativeFromSniffed(chosen);
            return;
        }
        if(index==streamCount){
            // Switch to website player so user can pick another internal server or site controls (e.g. Music)
            long pos=nativePlayer!=null?nativePlayer.currentPositionMs():currentResumeMs;
            currentResumeMs=pos;
            if(player!=null){
                preferWebPlayer=true;
                sniffedNativeActive=false;
                if(controls!=null){controls.dispose();root.removeView(controls);controls=null;}
                if(nativePlayer!=null){
                    NativePlayer old=nativePlayer;
                    nativePlayer=null;
                    root.removeView(old);
                    old.release();
                }
                player.setVisibility(View.VISIBLE);
                player.onResume();
                player.requestFocus();
                android.widget.Toast.makeText(this,"Website player · Down/Up highlights servers & controls",android.widget.Toast.LENGTH_SHORT).show();
            }else if(!currentSiteUrl.isEmpty() && MovieSources.allowed(currentSiteUrl)){
                openSite(currentSiteUrl,false,true);
            }
            return;
        }
        if(index==streamCount+1){
            if(nativePlayer!=null)currentResumeMs=nativePlayer.currentPositionMs();
            autoFallbackCount=0;
            if(!advanceSiteFallback("switched")){
                stopPlayer();
                library.evaluateJavascript("restoreSource(true)",null);
            }
        }
    }
    private void onStreamSniffed(WebView p,StreamSniffer.StreamInfo info){
        if(player!=p || info==null)return;
        for(StreamSniffer.StreamInfo existing:sniffedStreams){
            if(existing.url.equals(info.url))return;
        }
        StreamSniffer.StreamInfo tagged=info.siteName.isEmpty()?info.withSite(currentSiteName,currentSiteUrl):info;
        sniffedStreams.add(tagged);
        sniffedStreams.sort((a,b)->Integer.compare(b.score(preferredLanguage),a.score(preferredLanguage)));
        if(nativePlayer!=null && sniffedNativeActive){
            refreshSourcesInNative();
            return;
        }
        if(preferWebPlayer || nativePlayer!=null)return;
        activeStreamIndex=0;
        startNativeFromSniffed(sniffedStreams.get(0));
    }
    private void startNativeFromSniffed(StreamSniffer.StreamInfo info){
        if(nativePlayer!=null || info==null)return;
        try{
            JSONObject movie=new JSONObject()
                .put("id",currentMovieId.isEmpty()?info.url:currentMovieId)
                .put("name",currentMovieTitle.isEmpty()?currentSiteName:currentMovieTitle)
                .put("stream",info.url)
                .put("hls",info.hls);
            sniffedNativeActive=true;
            stopHoverKeepAlive();
            closeFull();
            if(pointer!=null)pointer.hidePointer();
            if(player!=null){
                player.removeCallbacks(mediaPoll);
                player.onPause();
                player.setVisibility(View.GONE);
            }
            String badge=info.displayBadge(preferredLanguage);
            if(badge.isEmpty())badge=currentSiteName;
            String titleLine=currentMovieTitle.isEmpty()?badge:(currentMovieTitle+"  ·  "+badge);
            controls=new PlayerControls(this,titleLine,command->nativePlayer.control(command));
            nativePlayer=new NativePlayer(this,controls,movie,currentResumeMs,info.headers,preferredLanguage,new ArrayList<>(sniffedSubs));
            nativePlayer.setSources(buildSourceLabels(),activeStreamIndex);
            root.addView(nativePlayer);
            root.addView(controls);
            nativePlayer.start();
            android.widget.Toast.makeText(this,"Native TV Player · "+badge+" · Down for Audio/Subs/Quality/Sources",android.widget.Toast.LENGTH_SHORT).show();
            Log.i(TAG,"NativePlayer started ("+badge+") "+info.url);
        }catch(org.json.JSONException e){
            Log.w(TAG,"Failed native handoff",e);
        }
    }
    private void drainWebMedia(WebView p){
        if(player!=p || nativePlayer!=null || preferWebPlayer)return;
        p.evaluateJavascript("window.freedooomDrainMedia ? window.freedooomDrainMedia() : '[]'",raw->{
            if(player!=p || nativePlayer!=null || preferWebPlayer || raw==null || raw.length()<4 || "null".equals(raw))return;
            try{
                String unquoted=new JSONArray("["+raw+"]").optString(0,"[]");
                JSONArray items=new JSONArray(unquoted);
                for(int i=0;i<items.length();i++){
                    JSONObject item=items.optJSONObject(i);
                    if(item==null)continue;
                    String mediaUrl=item.optString("url");
                    String kind=item.optString("kind");
                    boolean hls=item.optBoolean("hls",false);
                    String ref=item.optString("referer",currentSiteUrl);
                    String playlist=item.optString("playlist","");
                    if("sub".equals(kind)){
                        if(StreamSniffer.isSubtitleCandidate(mediaUrl) && seenSubUrls.add(mediaUrl)){
                            StreamSniffer.SubtitleTrack sub=StreamSniffer.parseSubtitleUrl(mediaUrl);
                            if(sub!=null)sniffedSubs.add(sub);
                        }
                    }else if(!StreamSniffer.isNoiseUrl(mediaUrl) && triedStreams.add(mediaUrl)){
                        String cookie=CookieManager.getInstance().getCookie(mediaUrl);
                        Map<String,String> headers=StreamSniffer.normalizeHeaders(null,ref,currentWebUserAgent,cookie);
                        Log.i(TAG,"JS sniffed candidate (hls="+hls+", body="+playlist.length()+") "+mediaUrl);
                        if(playlist.contains("#EXTM3U")){
                            StreamSniffer.StreamInfo parsed=StreamSniffer.parsePlaylist(mediaUrl,headers,playlist);
                            if(parsed!=null){
                                p.post(()->onStreamSniffed(p,parsed));
                                continue;
                            }
                        }
                        snifferExec.execute(()->{
                            StreamSniffer.StreamInfo info=StreamSniffer.inspect(mediaUrl,headers,hls || StreamSniffer.isHls(mediaUrl));
                            if(info!=null){
                                p.post(()->onStreamSniffed(p,info));
                            }
                        });
                    }
                }
            }catch(Exception ignored){}
        });
    }
    private void updateHoverKeepAlive(){
        if(player==null)return;
        player.removeCallbacks(hoverKeepAlive);
        if(nativePlayer==null && siteUiActive){
            player.postDelayed(hoverKeepAlive,1100L);
        }else if(nativePlayer==null && pointer!=null){
            pointer.parkHoverAway(full!=null?full:player);
        }
    }
    private void stopHoverKeepAlive(){
        if(player!=null)player.removeCallbacks(hoverKeepAlive);
    }
    void savePosition(String id,long seconds,boolean finished){
        try{
            JSONObject positions=new JSONObject(progress.getString("positions","{}"));
            if(seconds==0)positions.remove(id);
            else positions.put(id,new JSONObject().put("seconds",seconds).put("updated",System.currentTimeMillis()));
            progress.edit().putString("positions",positions.toString()).apply();
            if(finished)library.evaluateJavascript("nativeProgress("+JSONObject.quote(id)+","+seconds+")",null);
        }catch(org.json.JSONException e){Log.w(TAG,"Invalid playback history",e);}
    }
    void nativeError(NativePlayer source){
        if(source!=nativePlayer)return;
        if(sniffedNativeActive){
            // Try next ranked stream automatically before falling back to website player
            int nextIdx=activeStreamIndex+1;
            if(nextIdx<sniffedStreams.size()){
                Log.i(TAG,"Stream #"+activeStreamIndex+" failed; trying next ranked stream #"+nextIdx);
                activeStreamIndex=nextIdx;
                StreamSniffer.StreamInfo next=sniffedStreams.get(nextIdx);
                if(!next.siteName.isEmpty())currentSiteName=next.siteName;
                if(!next.pageUrl.isEmpty())currentSiteUrl=next.pageUrl;
                if(controls!=null){controls.dispose();root.removeView(controls);controls=null;}
                nativePlayer=null;
                root.removeView(source);
                source.release();
                startNativeFromSniffed(next);
                return;
            }
            sniffedNativeActive=false;
            if(controls!=null){controls.dispose();root.removeView(controls);controls=null;}
            nativePlayer=null;
            root.removeView(source);
            source.release();
            if(player!=null){
                preferWebPlayer=true;
                player.setVisibility(View.VISIBLE);
                player.onResume();
                player.requestFocus();
                Log.i(TAG,"Sniffed native playback failed; resumed website player");
                return;
            }
            if(!currentSiteUrl.isEmpty() && MovieSources.allowed(currentSiteUrl)){
                Log.i(TAG,"All sniffed streams failed; opening website player "+currentSiteUrl);
                openSite(currentSiteUrl,false,true);
                return;
            }
        }
        stopPlayer();
        library.evaluateJavascript("nativeFailed()",null);
    }
    private void browseProvider(String index){
        if(index==null || !index.matches("[0-9]{1,4}"))return;
        JSONObject site=providers.optJSONObject(Integer.parseInt(index));
        if(site==null)return;
        currentMovieId="";
        currentTmdbId="";
        currentMovieTitle="";
        currentSiteName=site.optString("adapter",site.optString("name"));
        currentSiteUrl=site.optString("url");
        currentResumeMs=0L;
        openSite(currentSiteUrl,true,false);
    }
    private void openSite(String url,boolean directory,boolean forceWebPlayer){
        stopPlayer();
        String host=android.net.Uri.parse(url).getHost();
        String originReferer="https://"+host+"/";
        fromDirectory=directory;
        preferWebPlayer=forceWebPlayer;
        currentSiteUrl=url;
        library.setVisibility(View.GONE);
        WebView p=player=browser();
        currentWebUserAgent=p.getSettings().getUserAgentString();
        p.setKeepScreenOn(true);
        p.getSettings().setSupportMultipleWindows(true);
        p.getSettings().setMediaPlaybackRequiresUserGesture(directory);
        CookieManager.getInstance().setAcceptThirdPartyCookies(p,true);
        pointer=new SitePointer(this);
        root.addView(pointer);
        // Install locally in each frame. No Android bridge or cross-origin access.
        boolean early=WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT);
        if(early)WebViewCompat.addDocumentStartJavaScript(p,remoteScript,Collections.singleton("*"));
        p.setWebChromeClient(new WebChromeClient(){
            public void onShowCustomView(View view,CustomViewCallback cb) {
                if(p!=player || full!=null){cb.onCustomViewHidden();return;}
                full=view;callback=cb;root.addView(view);pointer.bringToFront();
                view.requestFocus();
            }
            public void onHideCustomView(){if(p==player)closeFull();}
        });
        p.setWebViewClient(new WebViewClient(){
            public void onPageFinished(WebView v,String pageUrl){
                if(!early && player==p)p.evaluateJavascript(remoteScript,null);
                if(player==p && !preferWebPlayer && nativePlayer==null){
                    p.removeCallbacks(mediaPoll);
                    p.postDelayed(mediaPoll,1000L);
                }
            }
            public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                if(!r.isForMainFrame())return false;
                android.net.Uri link=r.getUrl();
                return !"https".equals(link.getScheme()) || !host.equals(link.getHost())
                    || link.getUserInfo()!=null || (link.getPort()!=-1 && link.getPort()!=443);
            }
            public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                if(player==p && !preferWebPlayer){
                    String reqUrl=r.getUrl().toString();
                    if(StreamSniffer.isSubtitleCandidate(reqUrl) && seenSubUrls.add(reqUrl)){
                        StreamSniffer.SubtitleTrack sub=StreamSniffer.parseSubtitleUrl(reqUrl);
                        if(sub!=null)sniffedSubs.add(sub);
                    }else if(StreamSniffer.isStreamCandidate(reqUrl) && triedStreams.add(reqUrl)){
                        String cookie=CookieManager.getInstance().getCookie(reqUrl);
                        Map<String,String> headers=StreamSniffer.normalizeHeaders(
                            r.getRequestHeaders(),originReferer,currentWebUserAgent,cookie);
                        Log.i(TAG,"Sniffer inspecting "+reqUrl);
                        snifferExec.execute(()->{
                            StreamSniffer.StreamInfo info=StreamSniffer.inspect(reqUrl,headers);
                            if(info!=null){
                                p.post(()->onStreamSniffed(p,info));
                            }else{
                                Log.w(TAG,"Sniffer inspect rejected "+reqUrl);
                            }
                        });
                    }
                }
                return null;
            }
            public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())p.post(()->{
                    if(player==p && !advanceSiteFallback("failed"))leaveSite(p,true);
                });
            }
            public void onReceivedHttpError(WebView v,WebResourceRequest r,WebResourceResponse response){
                if(r.isForMainFrame() && response.getStatusCode()>=400)p.post(()->{
                    if(player==p && !advanceSiteFallback("HTTP "+response.getStatusCode()))leaveSite(p,true);
                });
            }
        });
        Log.i(TAG,"Opening "+host+(forceWebPlayer?" (web player)":""));
        siteUiActive=false;
        navInFlight=false;
        p.loadUrl(url);
        if(!forceWebPlayer)p.postDelayed(mediaPoll,1500L);
        android.widget.Toast.makeText(this,
            forceWebPlayer?"Website player · Down/Up: Highlight controls · Back: Hide / Exit"
                :"Loading "+host+" · Native player launches automatically when video starts",
            android.widget.Toast.LENGTH_SHORT).show();
    }
    private void leaveSite(WebView p,boolean failed){
        if(player!=p)return;
        stopPlayer();
        library.evaluateJavascript((fromDirectory?"returnToProvider(":"restoreSource(")+failed+")",null);
    }
    void closeFull(){
        if(full!=null){
            root.removeView(full);full=null;
            WebChromeClient.CustomViewCallback cb=callback;
            callback=null;cb.onCustomViewHidden();
            if(player!=null)player.requestFocus();
        }
    }
    void stopPlayer(){
        if(autoPicker!=null){
            AutoStreamPicker ap=autoPicker;
            autoPicker=null;
            ap.cancel();
        }
        stopHoverKeepAlive();
        if(player!=null)player.removeCallbacks(mediaPoll);
        closeFull();
        siteUiActive=false;
        navInFlight=false;
        sniffedNativeActive=false;
        preferWebPlayer=false;
        activeStreamIndex=0;
        sniffedStreams.clear();
        sniffedSubs.clear();
        triedStreams.clear();
        seenSubUrls.clear();
        if(pointer!=null){pointer.cancelHold();root.removeView(pointer);pointer=null;}
        if(controls!=null){controls.dispose();root.removeView(controls);controls=null;}
        if(nativePlayer!=null){
            NativePlayer old=nativePlayer;
            nativePlayer=null;
            old.release();
            root.removeView(old);
            library.setVisibility(View.VISIBLE);
            library.requestFocus();
        }
        if(player!=null){
            WebView p=player; player=null; root.removeView(p); p.destroy(); library.setVisibility(View.VISIBLE); library.requestFocus();
        }
    }
    private void sendPress(KeyEvent event){
        super.dispatchKeyEvent(KeyEvent.changeAction(event,KeyEvent.ACTION_DOWN));
        super.dispatchKeyEvent(KeyEvent.changeAction(event,KeyEvent.ACTION_UP));
    }
    private static String siteCommand(int key){
        switch(key){
            case KeyEvent.KEYCODE_DPAD_DOWN:return "ArrowDown";
            case KeyEvent.KEYCODE_DPAD_UP:return "ArrowUp";
            case KeyEvent.KEYCODE_DPAD_LEFT:return "ArrowLeft";
            case KeyEvent.KEYCODE_DPAD_RIGHT:return "ArrowRight";
            case KeyEvent.KEYCODE_CAPTIONS:return "Subtitles";
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
            case KeyEvent.KEYCODE_PROG_YELLOW:return "Audio";
            case KeyEvent.KEYCODE_PROG_GREEN:return "Quality";
            case KeyEvent.KEYCODE_INFO:
            case KeyEvent.KEYCODE_GUIDE:
            case KeyEvent.KEYCODE_PROG_RED:
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_CHANNEL_DOWN:return "Controls";
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:return "PlayPause";
            case KeyEvent.KEYCODE_MEDIA_PLAY:return "Play";
            case KeyEvent.KEYCODE_MEDIA_PAUSE:return "Pause";
            case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD:return "Rewind";
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
            case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD:return "Forward";
            default:return null;
        }
    }
    private void dispatchSiteCommand(WebView p,String command,boolean repeat,KeyEvent fallback,boolean pointerIfUnhandled){
        if(repeat){
            long now=android.os.SystemClock.uptimeMillis();
            if(navInFlight || now-lastRepeatMs<68L)return;
            lastRepeatMs=now;
        }
        navInFlight=true;
        String js="window.freedooomDispatch?freedooomDispatch('"+command+"',"+repeat+"):"
            +"(window.freedooomRemote?(freedooomRemote('"+command+"',"+repeat+")?'1:0':'0:0'):'0:0')";
        p.evaluateJavascript(js,raw->{
            navInFlight=false;
            if(player!=p)return;
            String value=raw==null?"":raw.replace("\"","");
            String[] parts=value.split(":",2);
            String res=parts.length>0?parts[0]:"";
            siteUiActive=parts.length>1 && "1".equals(parts[1]);
            updateHoverKeepAlive();
            View target=full!=null?full:p;
            if("wake".equals(res)){
                pointer.reveal(target);
            }else if("hover".equals(res)){
                pointer.wakeHover(target);
            }else if(!"1".equals(res)){
                if(pointerIfUnhandled)pointer.showPointer(target);
                else if(fallback!=null)sendPress(fallback);
            }
        });
    }
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (autoPicker != null && autoPicker.isActive()) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) onBackPressed();
                return true;
            }
            return true;
        }
        // When a sniffed stream is playing natively in ExoPlayer, route keys to NativePlayer/PlayerControls first.
        if (nativePlayer!=null) {
            if(event.getKeyCode()==KeyEvent.KEYCODE_BACK){
                if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled())onBackPressed();
                return true;
            }
            if(controls.key(event))return true;
            String command = null;
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: command="toggle"; break;
                case KeyEvent.KEYCODE_MEDIA_PLAY: command="play"; break;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: command="pause"; break;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                case KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD: command="forward"; break;
                case KeyEvent.KEYCODE_MEDIA_REWIND:
                case KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD: command="rewind"; break;
            }
            if(command!=null) {
                if(event.getAction()==KeyEvent.ACTION_DOWN && (event.getRepeatCount()==0 || !"toggle".equals(command)))
                    nativePlayer.control(command);
                return true;
            }
            return true;
        }
        // A fullscreen WebView can otherwise consume Back before the pointer or site menu does.
        if(player!=null && event.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled())onBackPressed();
            return true;
        }
        if(player!=null){
            WebView p=player;
            View target=full!=null?full:p;
            KeyEvent copy=new KeyEvent(event);
            if(pointer.key(event,target,siteUiActive,
                ()->dispatchSiteCommand(p,"Enter",false,copy,false),
                ()->pointer.toggle(target)))return true;
            String key=siteCommand(event.getKeyCode());
            if(key!=null){
                if(event.getAction()==KeyEvent.ACTION_DOWN){
                    dispatchSiteCommand(p,key,event.getRepeatCount()>0,copy,false);
                }
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    public void onBackPressed(){
        if(autoPicker!=null && autoPicker.isActive()){
            stopPlayer();
            library.setVisibility(View.VISIBLE);
            library.requestFocus();
            library.evaluateJavascript("restoreSource(false)",null);
            return;
        }
        if(pointer!=null && pointer.hidePointer())return;
        if(controls!=null && controls.back())return;
        if(nativePlayer!=null) { stopPlayer(); library.evaluateJavascript("restoreSource(false)",null); return; }
        if(player!=null){
            WebView p=player;
            p.evaluateJavascript("window.freedooomDispatch?freedooomDispatch('Close',false):(window.freedooomRemote&&freedooomRemote('Close')?'1:0':'0:0')",raw->{
                if(player!=p)return;
                String value=raw==null?"":raw.replace("\"","");
                String[] parts=value.split(":",2);
                siteUiActive=parts.length>1 && "1".equals(parts[1]);
                updateHoverKeepAlive();
                if(!"1".equals(parts[0])){
                    if(fromDirectory && p.canGoBack())p.goBack();
                    else leaveSite(p,false);
                }
            });
        }
        else library.evaluateJavascript("goBack()",null);
    }
    public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)getWindow().getDecorView().setSystemUiVisibility(5894);
        else if(pointer!=null)pointer.cancelHold();
    }
    protected void onPause(){
        if(autoPicker!=null){
            AutoStreamPicker ap=autoPicker;
            autoPicker=null;
            ap.cancel();
            library.setVisibility(View.VISIBLE);
        }
        stopHoverKeepAlive();
        if(player!=null)player.removeCallbacks(mediaPoll);
        if(pointer!=null)pointer.cancelHold();
        if(nativePlayer!=null)nativePlayer.pause();
        if(player!=null)player.onPause();
        super.onPause();
    }
    protected void onResume(){
        super.onResume();
        if(player!=null){
            player.onResume();
            if(nativePlayer==null && !preferWebPlayer)player.postDelayed(mediaPoll,1100L);
        }
    }
    protected void onDestroy(){snifferExec.shutdownNow();stopPlayer();root.removeView(library);library.destroy();super.onDestroy();}
}
