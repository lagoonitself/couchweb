package com.freedooom.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;
import java.util.function.Consumer;

/** Controls for native open films only. */
final class PlayerControls extends FrameLayout {
    private static final int MINT=0xff81f5c7;
    private final Activity activity;
    private final String host;
    private final Consumer<String> send;
    private final LinearLayout panel;
    private final TextView clock, hint;
    private final SeekBar bar;
    private final String[] names;
    private final String[] keys={"audio","subs","quality","speed","fit","sources"};
    private final TextView[] tabs;
    private final GradientDrawable focusedTabBg;
    private final GradientDrawable restingTabBg;
    private JSONObject state=new JSONObject();
    private AlertDialog dialog;
    private int tab=-1, target=-1;
    private boolean introduced;
    private final Runnable hide=this::hidePanel;
    private long lastStep;

    private void hidePanel(){
        panel.animate().alpha(0f).translationY(dp(18)).setDuration(160).withEndAction(()->{
            if(target<0 && tab<0)setVisibility(GONE);
        }).start();
    }

    PlayerControls(Activity a, String site, Consumer<String> control){
        super(a);
        activity=a;host=site;send=control;
        names=new String[]{"Audio","Subtitles","Quality","Speed","Screen","Sources"};
        tabs=new TextView[names.length];
        focusedTabBg=new GradientDrawable();
        focusedTabBg.setColor(MINT);
        focusedTabBg.setCornerRadius(dp(99));
        restingTabBg=new GradientDrawable();
        restingTabBg.setColor(0x00000000);
        restingTabBg.setCornerRadius(dp(99));
        panel=new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(44),dp(40),dp(44),dp(26));
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x00090d12,0xe5090d12,0xff090d12}));
        addView(panel,new LayoutParams(-1,-2,Gravity.BOTTOM));
        clock=text(20);
        panel.addView(clock);
        bar=new SeekBar(a);
        bar.setFocusable(false);
        bar.setEnabled(false);
        bar.setProgressTintList(ColorStateList.valueOf(MINT));
        bar.setThumbTintList(ColorStateList.valueOf(MINT));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(0xff74808a));
        bar.setContentDescription("Movie timeline");
        panel.addView(bar,new LinearLayout.LayoutParams(-1,dp(36)));
        LinearLayout row=new LinearLayout(a);
        panel.addView(row);
        for(int i=0;i<tabs.length;i++){
            TextView label=tabs[i]=text(16);
            label.setText(names[i]);
            label.setGravity(Gravity.CENTER);
            row.addView(label,new LinearLayout.LayoutParams(0,dp(38),1));
        }
        hint=text(15);
        hint.setPadding(0,dp(10),0,0);
        hint.setTextColor(0xffd5d9df);
        panel.addView(hint);
        setVisibility(GONE);
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(int size){
        TextView t=new TextView(activity);
        t.setTextSize(size);t.setTextColor(0xffffffff);
        return t;
    }
    private static String time(int seconds){
        return String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,seconds/60%60,seconds%60);
    }
    boolean active(){return getVisibility()==VISIBLE;}
    int panelHeight(){return panel.getHeight();}
    void update(JSONObject next){
        state=next;
        if(!introduced && state.optInt("duration")>0){
            introduced=true;
            showPanel();
        }else if(active())render();
    }
    private void showPanel(){
        boolean wasHidden=getVisibility()!=VISIBLE;
        setVisibility(VISIBLE);
        panel.animate().cancel();
        if(wasHidden){
            panel.setAlpha(0f);
            panel.setTranslationY(dp(18));
        }
        panel.animate().alpha(1f).translationY(0f).setDuration(140).start();
        removeCallbacks(hide);
        if(target<0 && tab<0)postDelayed(hide,5000);
        render();
    }
    private int visibleTabCount(){
        JSONArray src=state.optJSONArray("sources");
        return (src!=null && src.length()>0)?tabs.length:tabs.length-1;
    }
    private void render(){
        int duration=Math.max(0,state.optInt("duration"));
        int position=target>=0?target:state.optInt("time");
        bar.setMax(duration);bar.setProgress(position);
        int height=state.optInt("height");
        String qTag=state.optString("qualityTag","");
        if(qTag.isEmpty() && height>0)qTag=height+"p";
        String activeAudio=state.optString("activeAudio","");
        StringBuilder meta=new StringBuilder();
        meta.append(time(position)).append("  /  ").append(time(duration)).append("      ").append(host);
        if(!qTag.isEmpty())meta.append("   ·   ").append(qTag);
        if(!activeAudio.isEmpty() && !activeAudio.startsWith("Track "))meta.append("   ·   ").append(activeAudio);
        if(state.optBoolean("ended"))meta.append("   ·   Finished");
        else if(state.optBoolean("paused"))meta.append("   ·   Paused");
        clock.setText(meta.toString());
        int count=visibleTabCount();
        if(tab>=count)tab=count-1;
        for(int i=0;i<tabs.length;i++){
            tabs[i].setVisibility(i<count?VISIBLE:GONE);
            tabs[i].setBackground(i==tab?focusedTabBg:restingTabBg);
            tabs[i].setTextColor(i==tab?0xff091411:0xffffffff);
            tabs[i].setSelected(i==tab);
        }
        hint.setText(tab>=0?"Left / Right to choose     OK to open     Up for timeline":
            target>=0?"Hold Left / Right to scrub     OK to seek     Back to cancel":
            state.optBoolean("ended")?"OK to replay     Back to return":
            !state.optBoolean("seekable",true)?"Seeking unavailable on this server     OK to play or pause     Down for Sources":
            "Left / Right to scrub     OK to play or pause     Down for settings");
    }
    void ended(){target=tab=-1;showPanel();removeCallbacks(hide);}
    boolean key(KeyEvent e){
        int code=e.getKeyCode();
        // Direct Sony TV remote shortcuts for Audio, Subtitles, Quality, and Info/Menu
        if(code==KeyEvent.KEYCODE_CAPTIONS || code==KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK
                || code==KeyEvent.KEYCODE_PROG_YELLOW || code==KeyEvent.KEYCODE_PROG_GREEN
                || code==KeyEvent.KEYCODE_INFO || code==KeyEvent.KEYCODE_MENU || code==KeyEvent.KEYCODE_PROG_RED){
            if(e.getAction()==KeyEvent.ACTION_DOWN && e.getRepeatCount()==0){
                if(code==KeyEvent.KEYCODE_INFO || code==KeyEvent.KEYCODE_MENU || code==KeyEvent.KEYCODE_PROG_RED){
                    tab=Math.max(0,tab);showPanel();
                }else{
                    tab=code==KeyEvent.KEYCODE_CAPTIONS?1:code==KeyEvent.KEYCODE_PROG_GREEN?2:0;
                    showPanel();openChoices();
                }
            }
            return true;
        }
        boolean ok=code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER;
        if(!ok && (code<KeyEvent.KEYCODE_DPAD_UP || code>KeyEvent.KEYCODE_DPAD_RIGHT))return false;
        if(ok && tab<0 && target<0){
            if(e.getAction()==KeyEvent.ACTION_DOWN)showPanel();
            return false;
        }
        if(e.getAction()!=KeyEvent.ACTION_DOWN || (ok && e.getRepeatCount()>0))return true;
        int dx=code==KeyEvent.KEYCODE_DPAD_LEFT?-1:code==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=code==KeyEvent.KEYCODE_DPAD_UP?-1:code==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        if(ok){
            if(tab>=0){openChoices();return true;}
            send.accept("seek:"+target);
            target=-1;
        }else if(dy!=0){
            if(target>=0)return true;
            tab=dy>0?Math.max(0,tab):-1;
        }else if(tab>=0){
            tab=Math.max(0,Math.min(visibleTabCount()-1,tab+dx));
        }else{
            int duration=state.optInt("duration");
            if(duration<=0){showPanel();hint.setText("Timeline unavailable on this source");return true;}
            if(!state.optBoolean("seekable",true)){
                showPanel();
                hint.setText("Seeking unavailable on this server     Down → Sources for seekable mirror");
                return true;
            }
            long now=SystemClock.uptimeMillis();
            if(e.getRepeatCount()>0 && now-lastStep<85)return true;
            lastStep=now;
            int step=e.getRepeatCount()>35?120:e.getRepeatCount()>9?30:10;
            target=Math.max(0,Math.min(duration-1,(target<0?state.optInt("time"):target)+dx*step));
        }
        showPanel();
        return true;
    }
    private void openChoices(){
        String key=keys[tab];
        JSONArray list=state.optJSONArray(key);
        AlertDialog.Builder builder=new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(names[tab])
            .setNegativeButton("Back",null);
        if(list==null || list.length()==0){
            builder.setMessage("No supported tracks available for this movie.");
        }else{
            String[] labels=new String[Math.min(list.length(),100)];
            for(int i=0;i<labels.length;i++)labels[i]=list.optString(i);
            builder.setSingleChoiceItems(labels,state.optInt(key+"Index",-1),(d,i)->{
                send.accept(key+":"+i);d.dismiss();tab=-1;showPanel();
            });
        }
        dialog=builder.show();
    }
    boolean back(){
        if(target<0 && tab<0)return false;
        tab=-1;target=-1;
        panel.animate().cancel();
        removeCallbacks(hide);setVisibility(GONE);
        return true;
    }
    void dispose(){
        panel.animate().cancel();
        removeCallbacks(hide);
        if(dialog!=null)dialog.dismiss();
    }
}
