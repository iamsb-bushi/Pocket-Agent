package io.github.iamsbbushi.pocketagent;
import androidx.test.core.app.ActivityScenario;
import java.util.concurrent.atomic.AtomicBoolean;

/** MainActivity may be RESUMED while its history is still loading off-main. */
final class ActivityReady {
    static ActivityScenario<MainActivity> launch(){
        ActivityScenario<MainActivity> scenario=ActivityScenario.launch(MainActivity.class);
        AtomicBoolean ready=new AtomicBoolean();long deadline=System.nanoTime()+30_000_000_000L;
        while(!ready.get()&&System.nanoTime()<deadline){
            scenario.onActivity(a->{try{java.lang.reflect.Field f=MainActivity.class.getDeclaredField("conversation");f.setAccessible(true);ready.set(f.get(a)!=null);}catch(Exception e){throw new AssertionError(e);}});
            if(!ready.get())try{Thread.sleep(50);}catch(InterruptedException e){Thread.currentThread().interrupt();scenario.close();throw new AssertionError(e);}
        }
        if(!ready.get()){scenario.close();throw new AssertionError("Local history did not finish loading");}
        return scenario;
    }
}
