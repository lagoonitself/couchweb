package com.freedooom.tv;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.Locale;
import java.util.function.Consumer;

/** D-pad controls shared by native playback sessions. */
final class PlayerControls extends FrameLayout {
    private final Activity activity;
    private final Consumer<String> send;
    private final LinearLayout panel;
    private final TextView clock, hint;
    private final ProgressBar bar;
    private final String[] names;
    private final String[] keys={"audio","subs","quality","speed","fit","sources"};
    private final TextView[] tabs;
    private final GradientDrawable focusedTabBg;
    private final GradientDrawable restingTabBg;
    private JSONObject state=new JSONObject();
    private Dialog dialog;
    private int tab=-1, target=-1;
    private boolean introduced;
    private final Runnable hide=this::hidePanel;
    private long lastStep;

    private void hidePanel(){
        if(!ValueAnimator.areAnimatorsEnabled()){
            if(target<0 && tab<0)setVisibility(GONE);
            return;
        }
        panel.animate().alpha(0f).translationY(dp(14)).setDuration(140)
            .setInterpolator(TvUi.EASE)
            .withEndAction(()->{
                if(target<0 && tab<0)setVisibility(GONE);
            }).start();
    }

    PlayerControls(Activity a, String site, Consumer<String> control){
        super(a);
        activity=a;send=control;
        names=new String[]{"Audio","Subtitles","Quality","Speed","Screen","Sources"};
        tabs=new TextView[names.length];
        focusedTabBg=new GradientDrawable();
        focusedTabBg.setColor(0xffffffff);
        focusedTabBg.setCornerRadius(dp(99));
        restingTabBg=new GradientDrawable();
        restingTabBg.setColor(0x24ffffff);
        restingTabBg.setStroke(Math.max(1,dp(1)),0x1fffffff);
        restingTabBg.setCornerRadius(dp(99));

        panel=new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(44),dp(68),dp(44),dp(28));
        panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0x00000000,0x85000000,0xdc000000,0xf8000000}));
        addView(panel,new LayoutParams(-1,-2,Gravity.BOTTOM));

        TextView heading=text(23);
        heading.setText(site);
        heading.setMaxLines(2);
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setTypeface(TvUi.display(a));
        heading.setLetterSpacing(-0.024f);
        heading.setShadowLayer(dp(4),0,dp(1),0xb0000000);
        panel.addView(heading);

        clock=text(14.5f);
        clock.setPadding(0,dp(6),0,dp(2));
        clock.setTextColor(0xffe5e5e5);
        clock.setTypeface(TvUi.medium(a));
        clock.setFontFeatureSettings("tnum");
        clock.setShadowLayer(dp(3),0,dp(1),0xa0000000);
        panel.addView(clock);

        // A read-only timeline. Remote scrubbing previews a target until OK commits it.
        bar=new ProgressBar(a,null,android.R.attr.progressBarStyleHorizontal) {
            private final Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                boolean scrubbing=target>=0;
                float radius=dp(scrubbing?7:5), middle=getHeight()/2f;
                float pad=dp(8);
                float end=getWidth()-pad;
                float x=pad+(end-pad)*getProgress()/Math.max(1,getMax());
                ink.setStyle(Paint.Style.STROKE);
                ink.setStrokeWidth(dp(4));
                ink.setStrokeCap(Paint.Cap.ROUND);
                ink.setColor(0x4dffffff);
                canvas.drawLine(pad,middle,end,middle,ink);
                ink.setColor(TvUi.RED);
                canvas.drawLine(pad,middle,x,middle,ink);
                ink.setStyle(Paint.Style.FILL);
                if(scrubbing){
                    ink.setColor(0xffffffff);
                    canvas.drawCircle(x,middle,radius+dp(2),ink);
                }
                ink.setColor(TvUi.RED);
                canvas.drawCircle(x,middle,radius,ink);
            }
        };
        bar.setContentDescription("Movie timeline");
        panel.addView(bar,new LinearLayout.LayoutParams(-1,dp(34)));

        LinearLayout row=new LinearLayout(a);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp=new LinearLayout.LayoutParams(-1,-2);
        rowLp.topMargin=dp(6);
        panel.addView(row,rowLp);
        for(int i=0;i<tabs.length;i++){
            TextView label=tabs[i]=text(14.5f);
            label.setText(names[i]);
            label.setTypeface(TvUi.medium(a));
            label.setGravity(Gravity.CENTER);
            label.setPadding(dp(20),0,dp(20),0);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(38));
            lp.rightMargin=dp(10);
            row.addView(label,lp);
        }

        hint=text(13);
        hint.setPadding(0,dp(12),0,0);
        hint.setTextColor(TvUi.MUTED);
        hint.setTypeface(TvUi.regular(a));
        panel.addView(hint);
        setVisibility(GONE);
    }

    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView text(float size){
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
        if(!ValueAnimator.areAnimatorsEnabled()){
            panel.setAlpha(1f);
            panel.setTranslationY(0f);
        }else{
            if(wasHidden){
                panel.setAlpha(0f);
                panel.setTranslationY(dp(14));
            }
            panel.animate().alpha(1f).translationY(0f).setDuration(160).setInterpolator(TvUi.EASE).start();
        }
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
        bar.setMax(duration);bar.setProgress(position);bar.invalidate();
        int height=state.optInt("height");
        String qTag=state.optString("qualityTag","");
        if(qTag.isEmpty() && height>0)qTag=height+"p";
        String activeAudio=state.optString("activeAudio","");
        StringBuilder meta=new StringBuilder();
        meta.append(time(position)).append("  /  ").append(time(duration));
        if(!qTag.isEmpty())meta.append("   ·   ").append(qTag);
        if(!activeAudio.isEmpty() && !activeAudio.startsWith("Track "))meta.append("   ·   ").append(activeAudio);
        if(state.optBoolean("rendered"))meta.append(state.optBoolean("seekable")?"   ·   Seekable":"   ·   No seek");
        if(state.optBoolean("ended"))meta.append("   ·   Finished");
        else if(state.optBoolean("paused"))meta.append("   ·   Paused");
        clock.setText(meta.toString());
        int count=visibleTabCount();
        if(tab>=count)tab=count-1;
        for(int i=0;i<tabs.length;i++){
            tabs[i].setVisibility(i<count?VISIBLE:GONE);
            boolean focused=i==tab;
            tabs[i].setBackground(focused?focusedTabBg:restingTabBg);
            tabs[i].setTextColor(focused?TvUi.INK_DARK:0xffffffff);
            tabs[i].setTypeface(focused?TvUi.semi(activity):TvUi.medium(activity));
            tabs[i].setSelected(focused);
        }
        hint.setText(tab>=0?"Left / Right to choose  ·  OK to open  ·  Up for timeline":
            target>=0?"Hold Left / Right to scrub  ·  OK to seek  ·  Back to cancel":
            state.optBoolean("ended")?"OK to replay  ·  Back to return":
            !state.optBoolean("seekable",true)?"Seeking unavailable on this server  ·  OK to play or pause  ·  Down for Sources":
            "Left / Right to scrub  ·  OK to play or pause  ·  Down for settings");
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
                hint.setText("Seeking unavailable on this server  ·  Down → Sources for seekable mirror");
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
    boolean choosing() { return dialog != null && dialog.isShowing(); }

    private void openChoices(){
        String key=keys[tab];
        JSONArray list=state.optJSONArray(key);
        java.util.function.IntConsumer pick = "sources".equals(key)
            ? ((MainActivity) activity).sourcePicker() : i -> send.accept(key + ":" + i);
        int count = list == null ? 0 : list.length();
        String[] labels=new String[count];
        for(int i=0;i<count;i++)labels[i]=list.optString(i);
        int active=state.optInt(key+"Index",-1);
        if("sources".equals(key) && active>=0 && active<count && state.optBoolean("rendered")){
            String[] lines = labels[active].split("\n", 2);
            if (lines.length == 2) {
                String provider = lines[0].split("  ·  ", 2)[0];
                String actual = state.optString("qualityTag", "");
                if (actual.isEmpty()) actual = "Unknown";
                String languages = state.optString("currentLanguages", "");
                if (!languages.isEmpty()) lines[1] = "Audio  " + languages;
                int w = state.optInt("width"), h = state.optInt("height");
                if (w > 0 && h > 0) actual += " (" + w + "×" + h + ")";
                labels[active] = provider + "  ·  " + actual + (state.optBoolean("seekable") ? "  ·  Seekable" : "  ·  No seek")
                    + "\n" + lines[1];
            }
        }
        String title="audio".equals(key)?"Audio track":names[tab];
        String note=count==0?"No options are available for this title.":null;
        if ("sources".equals(key)) {
            String audio = state.optString("activeAudio", "");
            String languages = state.optString("sourceLanguages", "");
            if (!audio.isEmpty()) note = "Playing · " + audio;
            if (!languages.isEmpty()) note = (note == null ? "" : note + "\n") + "Audio across sources · " + languages;
        }
        panel.setAlpha(0.32f);
        dialog=TvUi.choices(activity,title,note,labels,active,i->{
            pick.accept(i);
            tab=-1;
            showPanel();
        },this::showPanel);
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
