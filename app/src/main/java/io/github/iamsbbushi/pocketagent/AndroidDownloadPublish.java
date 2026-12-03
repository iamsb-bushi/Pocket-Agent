package io.github.iamsbbushi.pocketagent;

import android.content.Context;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** Same-UID, no-shell atomic publication. Android SELinux disallows hard links. */
final class AndroidDownloadPublish implements NetworkDownloads.Publisher {
    private final File helper;
    AndroidDownloadPublish(Context context){helper=new File(context.getApplicationInfo().nativeLibraryDir,"liblinux_exec.so");}
    @Override public void publish(File complete,File target) throws Exception {
        Process process=new ProcessBuilder(helper.getAbsolutePath(),"--publish-download",complete.getAbsolutePath(),target.getAbsolutePath()).redirectErrorStream(true).start();
        try {
            if(!process.waitFor(3,TimeUnit.SECONDS))throw new IOException("下载文件发布超时");
            if(process.exitValue()!=0){
                byte[] buffer=new byte[2048];int count=process.getInputStream().read(buffer);
                throw new IOException("下载文件发布失败："+(count>0?new String(buffer,0,count,StandardCharsets.UTF_8).trim():"native exit "+process.exitValue()));
            }
        }finally{process.destroy();}
    }
}
