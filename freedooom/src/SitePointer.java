package com.freedooom.tv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.Toast;

/** Optional remote mouse for site controls that don't accept keyboard focus. */
final class SitePointer extends View {
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density=getResources().getDisplayMetrics().density;
    private float x,y;
    private View heldPage;
    private final Runnable hold=()->{
        View page=heldPage;
        heldPage=null;
        if(page!=null && page.isAttachedToWindow())toggle(page);
    };

    SitePointer(Context context){
        super(context);
        setVisibility(INVISIBLE);
    }
    protected void onDraw(Canvas canvas){
        paint.setColor(0xff091411);
        canvas.drawCircle(x,y,8*density,paint);
        paint.setColor(0xff81f5c7);
        canvas.drawCircle(x,y,6*density,paint);
    }
    void cancelHold(){
        removeCallbacks(hold);
        heldPage=null;
    }
    boolean hidePointer(){
        cancelHold();
        if(getVisibility()!=VISIBLE)return false;
        setVisibility(INVISIBLE);
        return true;
    }
    void reveal(View page){
        x=page.getWidth()*.5f;y=page.getHeight()*.38f;
        dispatch(page,true);
    }
    private void toggle(View page){
        if(hidePointer())return;
        setVisibility(VISIBLE);
        x=getWidth()/2f;y=getHeight()/2f;
        dispatch(page,false);
        Toast.makeText(getContext(),"Arrows move    OK clicks    Back exits pointer",Toast.LENGTH_SHORT).show();
    }
    boolean key(KeyEvent event,View page,Runnable shortOK){
        int code=event.getKeyCode();
        if(code==KeyEvent.KEYCODE_MENU || code==KeyEvent.KEYCODE_PROG_BLUE){
            if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0)toggle(page);
            return true;
        }
        // Defer the click until release so holding OK never also activates a link.
        if(code==KeyEvent.KEYCODE_DPAD_CENTER || code==KeyEvent.KEYCODE_ENTER){
            if(event.getAction()==KeyEvent.ACTION_DOWN && event.getRepeatCount()==0){
                cancelHold();
                heldPage=page;
                postDelayed(hold,ViewConfiguration.getLongPressTimeout());
            }else if(event.getAction()==KeyEvent.ACTION_DOWN && event.isLongPress() && heldPage!=null){
                removeCallbacks(hold);
                hold.run();
            }else if(event.getAction()==KeyEvent.ACTION_UP && heldPage!=null){
                boolean tap=heldPage==page && !event.isCanceled();
                cancelHold();
                if(tap){
                    if(event.getEventTime()-event.getDownTime()>=ViewConfiguration.getLongPressTimeout())toggle(page);
                    else if(getVisibility()==VISIBLE)dispatch(page,true);
                    else shortOK.run();
                }
            }
            return true;
        }
        if(getVisibility()!=VISIBLE)return false;
        int dx=code==KeyEvent.KEYCODE_DPAD_LEFT?-1:code==KeyEvent.KEYCODE_DPAD_RIGHT?1:0;
        int dy=code==KeyEvent.KEYCODE_DPAD_UP?-1:code==KeyEvent.KEYCODE_DPAD_DOWN?1:0;
        if(dx==0 && dy==0)return false;
        if(event.getAction()==KeyEvent.ACTION_DOWN){
            float step=density*(event.getRepeatCount()>6?26:12);
            x=Math.max(0,Math.min(getWidth()-1,x+dx*step));
            y=Math.max(0,Math.min(getHeight()-1,y+dy*step));
            dispatch(page,false);
        }
        return true;
    }
    private void dispatch(View page,boolean click){
        invalidate();
        long now=SystemClock.uptimeMillis();
        if(click){
            MotionEvent e=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
            e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            page.dispatchTouchEvent(e);
            e.setAction(MotionEvent.ACTION_UP);
            page.dispatchTouchEvent(e);
            e.recycle();
        }else{
            // Chromium uses the tool type as well as the source to recognize hover.
            MotionEvent.PointerProperties mouse=new MotionEvent.PointerProperties();
            mouse.id=0;mouse.toolType=MotionEvent.TOOL_TYPE_MOUSE;
            MotionEvent.PointerCoords position=new MotionEvent.PointerCoords();
            position.x=x;position.y=y;
            MotionEvent e=MotionEvent.obtain(now,now,MotionEvent.ACTION_HOVER_MOVE,1,
                new MotionEvent.PointerProperties[]{mouse},new MotionEvent.PointerCoords[]{position},
                0,0,1,1,0,0,InputDevice.SOURCE_MOUSE,0);
            page.dispatchGenericMotionEvent(e);
            e.recycle();
        }
    }
}
