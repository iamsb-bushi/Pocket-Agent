package io.github.iamsbbushi.pocketagent;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;

/** Process metadata only: never changes UID, grants permissions, or touches another process. */
final class UserServiceProcessBootstrap {
    private UserServiceProcessBootstrap() {}

    static boolean shouldInitialize(int uid, String processName) {
        return (uid == 0 || uid == 2000) && processName == null;
    }

    static void initialize(int uid, String processName, String packageName, Object applicationInfo) throws ReflectiveOperationException {
        if (!shouldInitialize(uid, processName)) return;
        if (applicationInfo == null) throw new IllegalArgumentException("UserService ApplicationInfo 不能为空");
        Class<?> threadClass = Class.forName("android.app.ActivityThread");
        Object thread = threadClass.getMethod("currentActivityThread").invoke(null);
        if (thread == null) throw new IllegalStateException("UserService ActivityThread 尚未初始化");
        Field boundField = threadClass.getDeclaredField("mBoundApplication");
        boundField.setAccessible(true);
        // Never overwrite the real application's binding or an existing service binding.
        if (boundField.get(thread) != null) return;
        Class<?> dataClass = Class.forName("android.app.ActivityThread$AppBindData");
        Constructor<?> constructor = dataClass.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object data = constructor.newInstance();
        Field nameField = dataClass.getDeclaredField("processName");
        nameField.setAccessible(true);
        nameField.set(data, packageName + ":phone_shell");
        // currentPackageName() also dereferences AppBindData.appInfo during class loading.
        Field infoField = dataClass.getDeclaredField("appInfo");
        infoField.setAccessible(true);
        infoField.set(data, applicationInfo);
        boundField.set(thread, data);
    }
}
