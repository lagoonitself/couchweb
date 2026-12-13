package com.freedooom.tv;

import android.net.Uri;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceView;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DecoderReuseEvaluation;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.analytics.AnalyticsListener;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class NativePlayer extends FrameLayout implements Player.Listener {
    private static final String TAG="FreedooomNative";
    private static final float[] SPEEDS={0.75f,1f,1.25f,1.5f,2f};
    private final String id;
    private final String preferredLanguage;
    private boolean appliedPreferredLang;
    private int fit, speed=1;
    private long lastSaved=-1;
    private boolean rendered;
    private final MainActivity activity;
    private final PlayerControls controls;
    private final ExoPlayer engine;
    private final SurfaceView video;
    private final ProgressBar loading;
    private final TextView subtitles;
    private final List<Choice> choices=new ArrayList<>();
    private final JSONObject state=new JSONObject();
    private final Runnable timeout;
    private final Runnable tick=new Runnable(){
        @Override public void run(){
            refresh();
            if(engine.isPlaying() && Math.abs(engine.getCurrentPosition()-lastSaved)>=10000)save(false);
            postDelayed(this,500);
        }
    };

    NativePlayer(MainActivity activity, PlayerControls controls, JSONObject movie,long resume){
        this(activity,controls,movie,resume,Collections.emptyMap(),null,Collections.emptyList());
    }

    NativePlayer(MainActivity activity, PlayerControls controls, JSONObject movie,long resume,
                 Map<String,String> headers,String preferredLanguage,
                 List<StreamSniffer.SubtitleTrack> externalSubs){
        super(activity);
        this.activity=activity;
        this.controls=controls;
        this.preferredLanguage=preferredLanguage;
        id=movie.optString("id");
        try{
            state.put("speed",new JSONArray().put("0.75x").put("1x").put("1.25x").put("1.5x").put("2x"));
            state.put("fit",new JSONArray().put("Fit").put("Zoom to fill").put("Stretch"));
        }catch(JSONException e){throw new IllegalStateException(e);}
        timeout=()->activity.nativeError(this);
        setBackgroundColor(0xff000000);
        video=new SurfaceView(activity);
        addView(video);
        subtitles=new TextView(activity);
        subtitles.setTextColor(0xffffffff);
        subtitles.setBackgroundColor(0xbb000000);
        subtitles.setTextSize(22);
        subtitles.setGravity(Gravity.CENTER);
        subtitles.setPadding(16,4,16,4);
        subtitles.setVisibility(GONE);
        addView(subtitles,new LayoutParams(-2,-2,Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM));
        loading=new ProgressBar(activity);
        loading.setContentDescription("Loading "+movie.optString("name"));
        addView(loading,new LayoutParams(-2,-2,Gravity.CENTER));
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(15000);
        if(headers!=null && !headers.isEmpty()){
            String ua=headers.get("User-Agent");
            if(ua!=null && !ua.isEmpty())http.setUserAgent(ua);
            http.setDefaultRequestProperties(headers);
        }
        engine=new ExoPlayer.Builder(activity)
            .setMediaSourceFactory(new DefaultMediaSourceFactory(new StripPrefixDataSource.Factory(http)))
            .build();
        engine.addAnalyticsListener(new AnalyticsListener(){
            @Override public void onAudioInputFormatChanged(EventTime time,Format format,DecoderReuseEvaluation reuse){
                Log.i(TAG,"Audio input "+format.language+" "+format.sampleMimeType);
            }
        });
        engine.setAudioAttributes(AudioAttributes.DEFAULT,true);
        TrackSelectionParameters.Builder params=engine.getTrackSelectionParameters().buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true);
        String iso=StreamSniffer.isoCode(preferredLanguage);
        if(iso!=null)params.setPreferredAudioLanguage(iso);
        engine.setTrackSelectionParameters(params.build());
        engine.setVideoSurfaceView(video);
        engine.addListener(this);
        MediaItem.Builder itemBuilder=new MediaItem.Builder()
            .setMediaId(id)
            .setUri(movie.optString("stream"));
        if(movie.optBoolean("hls",false))itemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8);
        if(externalSubs!=null && !externalSubs.isEmpty()){
            List<MediaItem.SubtitleConfiguration> configs=new ArrayList<>();
            for(StreamSniffer.SubtitleTrack sub:externalSubs){
                configs.add(new MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                    .setMimeType(sub.mimeType)
                    .setLanguage(sub.language)
                    .setLabel(sub.label)
                    .build());
            }
            itemBuilder.setSubtitleConfigurations(configs);
        }
        engine.setMediaItem(itemBuilder.build(),resume);
    }

    void setSources(JSONArray labels,int activeIndex){
        try{
            state.put("sources",labels).put("sourcesIndex",activeIndex);
            refresh();
        }catch(JSONException ignored){}
    }

    long currentPositionMs(){
        return Math.max(0L,engine.getCurrentPosition());
    }

    void start(){
        engine.prepare();
        engine.play();
        post(tick);
    }
    void pause(){engine.pause();save(false);}
    private void save(boolean finished){
        if(!rendered || engine.getDuration()<=0)return;
        long position=engine.getCurrentPosition();
        lastSaved=position;
        long seconds=position<5000 || position>=engine.getDuration()-5000?0:position/1000;
        activity.savePosition(id,seconds,finished);
    }
    void release(){
        save(true);
        removeCallbacks(timeout);
        removeCallbacks(tick);
        engine.removeListener(this);
        engine.release();
    }
    @Override public void onPlayerError(PlaybackException error){
        Log.w(TAG,error.getErrorCodeName(),error);
        // STATE_IDLE clears the buffering timer immediately after an error.
        post(()->activity.nativeError(this));
    }
    @Override public void onPlaybackStateChanged(int state){
        removeCallbacks(timeout);
        boolean buffering=state==Player.STATE_BUFFERING;
        loading.setVisibility(buffering?VISIBLE:GONE);
        if(buffering)postDelayed(timeout,30000);
        if(state==Player.STATE_ENDED){
            save(false);
            refresh();
            controls.ended();
        }
    }
    @Override public void onCues(CueGroup group){
        StringBuilder lines=new StringBuilder();
        for(Cue cue:group.cues){
            if(cue.text==null)continue;
            if(lines.length()>0)lines.append('\n');
            lines.append(cue.text);
        }
        subtitles.setText(lines);
        subtitles.setVisibility(lines.length()==0?GONE:VISIBLE);
        if(lines.length()>0)Log.d(TAG,"Caption at "+engine.getCurrentPosition());
    }

    private static final class Choice {
        final Tracks.Group group;
        final int index;
        final String label;
        Choice(Tracks.Group group,int index,String label){
            this.group=group;this.index=index;this.label=label;
        }
        Format format(){return group.getTrackFormat(index);}
    }

    private void addTracks(Tracks tracks,int type,String key) throws JSONException {
        List<Choice> options=new ArrayList<>();
        for(Tracks.Group group:tracks.getGroups()){
            if(group.getType()!=type)continue;
            for(int i=0;i<group.length;i++){
                if(!group.isTrackSupported(i))continue;
                Format f=group.getTrackFormat(i);
                String label;
                if(type==C.TRACK_TYPE_VIDEO){
                    if(f.height<=0)continue;
                    label=f.width+" x "+f.height;
                }else{
                    label=f.label;
                    if(label==null || label.isEmpty())label=f.language==null||"und".equals(f.language)?
                        "Track "+(options.size()+1):Locale.forLanguageTag(f.language).getDisplayName();
                    if(type==C.TRACK_TYPE_AUDIO && f.channelCount>0)label+="  "+f.channelCount+"ch";
                }
                // Collapse equivalent encodings, retaining the active one when present.
                int duplicate=-1;
                for(int j=0;j<options.size();j++)if(options.get(j).label.equals(label))duplicate=j;
                Choice item=new Choice(group,i,label);
                if(duplicate<0)options.add(item);
                else if(group.isTrackSelected(i))options.set(duplicate,item);
            }
        }
        if(type==C.TRACK_TYPE_VIDEO)options.sort((a,b)->Integer.compare(b.format().height,a.format().height));
        JSONArray labels=new JSONArray();
        int selected=-1;
        if(!options.isEmpty() && type!=C.TRACK_TYPE_AUDIO){
            labels.put(type==C.TRACK_TYPE_VIDEO?"Auto":"Off");
            selected=0;
        }
        boolean auto=type==C.TRACK_TYPE_VIDEO && engine.getTrackSelectionParameters().overrides.values()
            .stream().noneMatch(o->o.getType()==C.TRACK_TYPE_VIDEO);
        for(Choice item:options){
            if(!auto && item.group.isTrackSelected(item.index))selected=labels.length();
            labels.put(item.label);
        }
        choices.addAll(options);
        state.put(key,labels).put(key+"Index",selected);
    }
    @Override public void onTracksChanged(Tracks tracks){
        choices.clear();
        try{
            addTracks(tracks,C.TRACK_TYPE_AUDIO,"audio");
            addTracks(tracks,C.TRACK_TYPE_TEXT,"subs");
            addTracks(tracks,C.TRACK_TYPE_VIDEO,"quality");
            if(!appliedPreferredLang && preferredLanguage!=null && !preferredLanguage.isEmpty()
                    && !"Original".equalsIgnoreCase(preferredLanguage)){
                int audioIdx=findTrackIndex(C.TRACK_TYPE_AUDIO,preferredLanguage);
                if(audioIdx>=0){
                    appliedPreferredLang=true;
                    select(C.TRACK_TYPE_AUDIO,audioIdx);
                    return;
                }
                int subIdx=findTrackIndex(C.TRACK_TYPE_TEXT,preferredLanguage);
                if(subIdx<0)subIdx=findTrackIndex(C.TRACK_TYPE_TEXT,"English");
                if(subIdx>=0){
                    appliedPreferredLang=true;
                    select(C.TRACK_TYPE_TEXT,subIdx);
                    return;
                }
            }
            Log.i(TAG,"Tracks "+state);
            refresh();
        }catch(JSONException e){throw new IllegalStateException(e);}
    }
    private int findTrackIndex(int type,String language){
        int idx=0;
        for(Choice choice:choices){
            if(choice.group.getType()!=type)continue;
            Format f=choice.format();
            if(StreamSniffer.matchesLanguage(choice.label,language)
                    || StreamSniffer.matchesLanguage(f.language,language)
                    || StreamSniffer.matchesLanguage(f.label,language)){
                return idx;
            }
            idx++;
        }
        return -1;
    }
    private void select(int type,int index){
        TrackSelectionParameters.Builder builder=engine.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(type).setTrackTypeDisabled(type,index<0 && type==C.TRACK_TYPE_TEXT);
        if(index>=0){
            for(Choice choice:choices){
                if(choice.group.getType()!=type || index--!=0)continue;
                builder.setOverrideForType(new TrackSelectionOverride(choice.group.getMediaTrackGroup(),choice.index));
                break;
            }
        }
        engine.setTrackSelectionParameters(builder.build());
        onTracksChanged(engine.getCurrentTracks());
    }
    void control(String command){
        String[] parts=command.split(":",2);
        int index=parts.length==2?Integer.parseInt(parts[1]):0;
        switch(parts[0]){
            case "toggle": if(engine.getPlayWhenReady() && engine.getPlaybackState()!=Player.STATE_ENDED){pause();break;}
            case "play":
                if(engine.getPlaybackState()==Player.STATE_ENDED)engine.seekTo(0);
                engine.play();break;
            case "pause":pause();break;
            case "seek":engine.seekTo(index*1000L);break;
            case "forward":engine.seekForward();break;
            case "rewind":engine.seekBack();break;
            case "audio":select(C.TRACK_TYPE_AUDIO,index);break;
            case "subs":select(C.TRACK_TYPE_TEXT,index-1);break;
            case "quality":select(C.TRACK_TYPE_VIDEO,index-1);break;
            case "speed":speed=index;engine.setPlaybackSpeed(SPEEDS[index]);break;
            case "fit":fit=index;onVideoSizeChanged(engine.getVideoSize());break;
            case "sources":activity.selectSource(index);return;
        }
        refresh();
        Log.i(TAG,command+" position="+engine.getCurrentPosition());
    }
    private void refresh(){
        try{
            state.put("duration",Math.max(0,engine.getDuration()/1000))
                .put("time",engine.getCurrentPosition()/1000)
                .put("height",engine.getVideoSize().height)
                .put("speedIndex",speed).put("fitIndex",fit)
                .put("ended",engine.getPlaybackState()==Player.STATE_ENDED)
                .put("paused",!engine.getPlayWhenReady() || engine.getPlaybackState()==Player.STATE_ENDED);
        }catch(JSONException e){throw new IllegalStateException(e);}
        controls.update(state);
        int bottom=controls.active()?controls.panelHeight():getHeight()/12;
        subtitles.setTranslationY(-bottom);
    }
    @Override public void onIsPlayingChanged(boolean playing){
        setKeepScreenOn(playing);
        Log.i(TAG,"Playing="+playing+" position="+engine.getCurrentPosition());
    }
    @Override public void onRenderedFirstFrame(){
        rendered=true;
        Log.i(TAG,"First frame "+engine.getVideoSize().width+"x"+engine.getVideoSize().height);
    }
    @Override public void onVideoSizeChanged(VideoSize size){
        if(size.height==0 || size.width==0 || getWidth()==0 || getHeight()==0)return;
        float ratio=size.width*size.pixelWidthHeightRatio/size.height;
        int scaled=Math.round(getHeight()*ratio);
        int width=fit==1?Math.max(getWidth(),scaled):Math.min(getWidth(),scaled);
        video.setLayoutParams(fit==2?new LayoutParams(-1,-1):
            new LayoutParams(width,Math.round(width/ratio),Gravity.CENTER));
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
        super.onSizeChanged(w,h,oldw,oldh);
        onVideoSizeChanged(engine.getVideoSize());
    }
}
