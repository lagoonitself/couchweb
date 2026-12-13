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
import java.util.Collections;
import org.json.JSONArray;
import org.json.JSONObject;
import android.util.Log;

public class MainActivity extends Activity {
    private static final String TAG = "Freedooom";
    private boolean fromDirectory;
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
                    String target=MovieSources.watchUrl(uri.getQueryParameter("site"),
                        uri.getQueryParameter("id"),uri.getQueryParameter("title"));
                    if(MovieSources.allowed(target))openSite(target,false);
                    else library.evaluateJavascript("restoreSource(true)",null);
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
            nativePlayer=new NativePlayer(this,controls,movie,resume);
            root.addView(nativePlayer);
            root.addView(controls);
            nativePlayer.start();
            return;
        }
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
        stopPlayer();
        library.evaluateJavascript("nativeFailed()",null);
    }
    private void browseProvider(String index){
        if(index==null || !index.matches("[0-9]{1,4}"))return;
        JSONObject site=providers.optJSONObject(Integer.parseInt(index));
        if(site==null)return;
        openSite(site.optString("url"),true);
    }
    private void openSite(String url,boolean directory){
        stopPlayer();
        String host=android.net.Uri.parse(url).getHost();
        fromDirectory=directory;
        library.setVisibility(View.GONE);
        WebView p=player=browser();
        p.setKeepScreenOn(true);
        p.getSettings().setSupportMultipleWindows(true);
        p.getSettings().setMediaPlaybackRequiresUserGesture(directory);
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
            public void onPageFinished(WebView v,String url){
                if(!early && player==p)p.evaluateJavascript(remoteScript,null);
            }
            public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                if(!r.isForMainFrame())return false;
                android.net.Uri link=r.getUrl();
                return !"https".equals(link.getScheme()) || !host.equals(link.getHost())
                    || link.getUserInfo()!=null || (link.getPort()!=-1 && link.getPort()!=443);
            }
            public void onReceivedError(WebView v,WebResourceRequest r,WebResourceError e){
                if(r.isForMainFrame())p.post(()->leaveSite(p,true));
            }
            public void onReceivedHttpError(WebView v,WebResourceRequest r,WebResourceResponse response){
                if(r.isForMainFrame() && response.getStatusCode()>=400)p.post(()->leaveSite(p,true));
            }
        });
        Log.i(TAG,"Opening "+host);
        p.loadUrl(url);
        android.widget.Toast.makeText(this,"Hold OK for pointer    Menu or Blue also works",android.widget.Toast.LENGTH_SHORT).show();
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
            player.requestFocus();
        }
    }
    void stopPlayer(){
        closeFull();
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
            case KeyEvent.KEYCODE_CAPTIONS:return "Subtitles";
            case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
            case KeyEvent.KEYCODE_PROG_YELLOW:return "Audio";
            case KeyEvent.KEYCODE_PROG_GREEN:return "Quality";
            default:return null;
        }
    }
    public boolean dispatchKeyEvent(KeyEvent event) {
        // A fullscreen WebView can otherwise consume Back before the pointer does.
        if(player!=null && event.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(event.getAction()==KeyEvent.ACTION_UP && !event.isCanceled())onBackPressed();
            return true;
        }
        if(player!=null && pointer.key(event,full!=null?full:player,()->sendPress(event)))return true;
        String key=siteCommand(event.getKeyCode());
        if(player!=null && !fromDirectory && key!=null){
            if(event.getAction()==KeyEvent.ACTION_DOWN){
                WebView p=player;
                KeyEvent press=new KeyEvent(event);
                p.evaluateJavascript("window.freedooomRemote && freedooomRemote('"+key+"',"+(event.getRepeatCount()>0)+")",result->{
                    if(player!=p)return;
                    // Only Catflix's known touch surface needs a real wake-up tap.
                    if("\"wake\"".equals(result)&&"Catflix".equals(MovieSources.adapter(String.valueOf(p.getUrl()))))
                        pointer.reveal(full!=null?full:p);
                    else if(!"true".equals(result))sendPress(press);
                });
            }
            return true;
        }
        if (nativePlayer!=null) {
            if(controls.key(event))return true;
            String command = null;
            switch (event.getKeyCode()) {
                case KeyEvent.KEYCODE_DPAD_CENTER:
                case KeyEvent.KEYCODE_ENTER:
                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: command="toggle"; break;
                case KeyEvent.KEYCODE_MEDIA_PLAY: command="play"; break;
                case KeyEvent.KEYCODE_MEDIA_PAUSE: command="pause"; break;
                case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: command="forward"; break;
                case KeyEvent.KEYCODE_MEDIA_REWIND: command="rewind"; break;
            }
            if(command!=null) {
                if(event.getAction()==KeyEvent.ACTION_DOWN && (event.getRepeatCount()==0 || !"toggle".equals(command)))
                    nativePlayer.control(command);
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
    }
    public void onBackPressed(){
        if(pointer!=null && pointer.hidePointer())return;
        if(controls!=null && controls.back())return;
        if(player!=null){
            WebView p=player;
            p.evaluateJavascript("window.freedooomRemote && freedooomRemote('Close')",result->{
                if(!"true".equals(result))leaveSite(p,false);
            });
        }
        else if(nativePlayer!=null) { stopPlayer(); library.evaluateJavascript("restoreSource()",null); }
        else library.evaluateJavascript("goBack()",null);
    }
    public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus)getWindow().getDecorView().setSystemUiVisibility(5894);
    }
    protected void onPause(){
        if(pointer!=null)pointer.cancelHold();
        if(nativePlayer!=null)nativePlayer.pause();
        if(player!=null)player.onPause();
        super.onPause();
    }
    protected void onResume(){super.onResume();if(player!=null)player.onResume();}
    protected void onDestroy(){stopPlayer();root.removeView(library);library.destroy();super.onDestroy();}
}
