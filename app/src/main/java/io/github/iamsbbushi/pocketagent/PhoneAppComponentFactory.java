package io.github.iamsbbushi.pocketagent;

import android.app.AppComponentFactory;
import android.app.Application;
import android.content.pm.ApplicationInfo;
import android.os.Process;
import android.util.Log;
import androidx.annotation.Keep;
import androidx.annotation.RequiresApi;

/** Early initialization, before Shizuku's makeApplication() reaches the OEM resource preloader. */
@Keep
@RequiresApi(28)
public final class PhoneAppComponentFactory extends AppComponentFactory {
    @Keep public PhoneAppComponentFactory() {}

    @Override
    @RequiresApi(29)
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo appInfo) {
        int uid = Process.myUid();
        if (!BuildConfig.APPLICATION_ID.equals(appInfo.packageName)
                || !UserServiceProcessBootstrap.shouldInitialize(uid, Application.getProcessName())) return cl;
        try {
            // Xiaomi/MTK calls Application.getProcessName().equals(...) from LoadedApk.
            // app_process + ActivityThread.systemMain() has no AppBindData, so that call
            // crashes before ShellUserService's constructor. Set only this process's name.
            UserServiceProcessBootstrap.initialize(uid, Application.getProcessName(), appInfo.packageName, appInfo);
            Log.i("PhoneShizuku", "UserService process metadata initialized: " + Application.getProcessName());
        } catch (Exception exception) {
            Log.e("PhoneShizuku", "Cannot initialize UserService process metadata", exception);
        }
        return cl;
    }
}
