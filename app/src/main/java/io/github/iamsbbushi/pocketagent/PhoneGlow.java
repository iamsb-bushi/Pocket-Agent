package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import android.graphics.*;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.*;
import android.animation.ValueAnimator;
import android.view.animation.LinearInterpolator;

/** System overlay only: no Activity host, accessibility substitute or in-app fallback. */
final class PhoneGlow {
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static Context application;
    private static String owner="";
    private static EdgeView view;
    private static WindowManager window;
    static boolean permitted(Context context){return Settings.canDrawOverlays(context.getApplicationContext());}
    static String permissionStatus(Context context){return permitted(context)?"系统悬浮窗已授权；跨 App 显示跑马灯":"系统悬浮窗未授权；跑马灯不显示，不会回退到软件内";}
    static void begin(Context context,String turn){MAIN.post(()->{application=context.getApplicationContext();if(turn.equals(owner)&&view!=null&&permitted(application))return;owner=turn;refresh();});}
    static void end(String turn){MAIN.post(()->{if(turn.equals(owner)){owner="";remove();}});}
    static void refresh(){if(Looper.myLooper()!=Looper.getMainLooper()){MAIN.post(PhoneGlow::refresh);return;}
        remove();if(owner.isEmpty()||application==null||!new Prefs(application).phoneGlowEnabled()||!permitted(application))return;
        view=new EdgeView(application);
        try{
            window=(WindowManager)application.getSystemService(Context.WINDOW_SERVICE);
            WindowManager.LayoutParams p=new WindowManager.LayoutParams(-1,-1,WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE|WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN|WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,PixelFormat.TRANSLUCENT);
            p.setTitle("OpenCodePhone.PhoneGlow");
            // Android 12+ rejects pass-through touches from overly opaque SAW windows.
            // https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_NOT_TOUCHABLE
            p.alpha=0.75f;
            if(android.os.Build.VERSION.SDK_INT>=31){android.hardware.input.InputManager input=application.getSystemService(android.hardware.input.InputManager.class);
                if(input!=null)p.alpha=Math.max(0f,Math.min(p.alpha,input.getMaximumObscuringOpacityForTouch()));}
            p.gravity=Gravity.TOP|Gravity.START;if(android.os.Build.VERSION.SDK_INT>=28)p.layoutInDisplayCutoutMode=WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.addView(view,p);
        }catch(RuntimeException error){remove();android.util.Log.w("PhoneGlow","Overlay unavailable",error);}
    }
    static boolean visibleForTest(){return window!=null&&view!=null&&view.isAttachedToWindow();}
    static int windowTypeForTest(){return view!=null&&window!=null?((WindowManager.LayoutParams)view.getLayoutParams()).type:0;}
    static float opacityForTest(){return view!=null&&window!=null?((WindowManager.LayoutParams)view.getLayoutParams()).alpha:0f;}
    static boolean touchTransparentForTest(){
        if(view==null||view.isClickable()||view.isFocusable())return false;
        if(window==null)return false;
        WindowManager.LayoutParams p=(WindowManager.LayoutParams)view.getLayoutParams();
        int flags=WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE|WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        return (p.flags&flags)==flags;
    }
    static void shutdown(){MAIN.post(()->{owner="";remove();});}
    private static void remove(){if(view!=null){view.stop();try{if(window!=null)window.removeViewImmediate(view);}catch(RuntimeException ignored){}}view=null;window=null;}
    static final class EdgeView extends View {
        private final Paint stroke=new Paint(Paint.ANTI_ALIAS_FLAG),halo=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Matrix rotation=new Matrix();private final RectF bounds=new RectF();private final ValueAnimator animator=ValueAnimator.ofFloat(0,360);private float angle;
        private SweepGradient shader;private long lastFrame;
        EdgeView(Context context){super(context);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);setClickable(false);setFocusable(false);setLayerType(LAYER_TYPE_SOFTWARE,null);
            stroke.setStyle(Paint.Style.STROKE);halo.setStyle(Paint.Style.STROKE);float d=getResources().getDisplayMetrics().density;stroke.setStrokeWidth(3*d);halo.setStrokeWidth(7*d);halo.setMaskFilter(new BlurMaskFilter(7*d,BlurMaskFilter.Blur.NORMAL));
            animator.setDuration(3200);animator.setRepeatCount(ValueAnimator.INFINITE);animator.setInterpolator(new LinearInterpolator());animator.addUpdateListener(a->{
                long now=android.os.SystemClock.uptimeMillis();if(now-lastFrame<33)return;lastFrame=now;angle=(float)a.getAnimatedValue();invalidate();});}
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();animator.start();}
        @Override protected void onDetachedFromWindow(){stop();super.onDetachedFromWindow();}
        void stop(){animator.cancel();}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){super.onSizeChanged(w,h,oldw,oldh);
            shader=new SweepGradient(w/2f,h/2f,new int[]{0xff3b82f6,0xff8b5cf6,0xfff472b6,0xffffa726,0xff60e5d2,0xff3b82f6},null);stroke.setShader(shader);halo.setShader(shader);}
        @Override protected void onDraw(Canvas canvas){super.onDraw(canvas);float d=getResources().getDisplayMetrics().density;
            if(shader==null)return;rotation.setRotate(angle,getWidth()/2f,getHeight()/2f);shader.setLocalMatrix(rotation);halo.setAlpha(120);
            bounds.set(4*d,4*d,getWidth()-4*d,getHeight()-4*d);canvas.drawRoundRect(bounds,28*d,28*d,halo);canvas.drawRoundRect(bounds,28*d,28*d,stroke);}
    }
}
