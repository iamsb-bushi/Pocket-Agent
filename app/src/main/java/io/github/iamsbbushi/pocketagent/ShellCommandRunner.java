package io.github.iamsbbushi.pocketagent;

import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/** Bounded command capture shared by the shell-UID service and JVM tests. */
final class ShellCommandRunner {
    interface Terminator { void terminate(Process process); }
    private final Set<Job> active = ConcurrentHashMap.newKeySet();
    private final Terminator terminator;

    ShellCommandRunner(Terminator terminator) { this.terminator = terminator; }

    JSONObject run(ProcessBuilder builder, int timeoutMs, int outputBytes) throws Exception {
        return run(builder,timeoutMs,outputBytes,null,null);
    }

    JSONObject run(ProcessBuilder builder, int timeoutMs, int outputBytes,
                   String sessionPrefix, java.util.function.IntConsumer groupTerminator) throws Exception {
        return run(builder.redirectErrorStream(true).start(), timeoutMs, outputBytes, sessionPrefix, groupTerminator);
    }

    JSONObject run(Process process, int timeoutMs, int outputBytes) throws Exception {
        return run(process, timeoutMs, outputBytes, null, null);
    }

    JSONObject run(Process process, int timeoutMs, int outputBytes,
                   String sessionPrefix, java.util.function.IntConsumer groupTerminator) throws Exception {
        if(sessionPrefix != null && (sessionPrefix.length()>96 || groupTerminator==null))
            throw new IllegalArgumentException("Invalid session handshake");
        int timeout = Math.max(100, Math.min(60_000, timeoutMs));
        int limit = Math.max(128, Math.min(256 * 1024, outputBytes));
        long start = System.nanoTime();
        process.getOutputStream().close();
        Job job = new Job(process,groupTerminator);
        active.add(job);
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        boolean[] truncated = {false};
        Thread reader = new Thread(() -> {
            try (InputStream input = process.getInputStream()) {
                if(sessionPrefix != null) {
                    ByteArrayOutputStream header=new ByteArrayOutputStream();int value;
                    while(header.size()<128 && (value=input.read())!=-1) {header.write(value);if(value=='\n')break;}
                    String line=new String(header.toByteArray(),StandardCharsets.US_ASCII);
                    boolean accepted=false;
                    if(line.startsWith(sessionPrefix) && line.endsWith("\n")) {
                        try {
                            int pid=Integer.parseInt(line.substring(sessionPrefix.length()).trim());
                            if(pid>1){job.groupPid=pid;accepted=true;if(job.terminated)killGroup(job);}
                        }catch(NumberFormatException ignored){}
                    }
                    if(!accepted)capture(captured,truncated,header.toByteArray(),header.size(),limit);
                }
                byte[] buffer = new byte[4096];
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    capture(captured,truncated,buffer,count,limit);
                }
            } catch (Exception ignored) { /* Cancellation closes the stream. */ }
        }, "phone-shell-output");
        reader.setDaemon(true);
        reader.start();
        boolean timedOut = false;
        int exitCode = -1;
        try {
            if (!process.waitFor(timeout, TimeUnit.MILLISECONDS)) {
                timedOut = true;
                terminate(job);
            }
            if (process.waitFor(1500, TimeUnit.MILLISECONDS)) exitCode = process.exitValue();
            reader.join(1500);
            if (reader.isAlive()) process.getInputStream().close();
            String output;
            synchronized (captured) { output = new String(captured.toByteArray(), StandardCharsets.UTF_8); }
            return new JSONObject().put("ok", exitCode == 0 && !timedOut && !job.cancelled)
                    .put("exit_code", exitCode).put("output", output).put("timed_out", timedOut)
                    .put("cancelled", job.cancelled).put("truncated", truncated[0])
                    .put("duration_ms", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start))
                    .put("process_group",job.groupPid);
        } finally {
            if (process.isAlive()) terminate(job);
            active.remove(job);
        }
    }

    void cancelAll() {
        for (Job job : active) { job.cancelled = true; terminate(job); }
    }

    int activeCount() { return active.size(); }

    private static void capture(ByteArrayOutputStream captured,boolean[] truncated,byte[] buffer,int count,int limit) {
        synchronized(captured) {
            int useful=Math.max(0,Math.min(count,limit-captured.size()));captured.write(buffer,0,useful);
            if(useful!=count)truncated[0]=true;
        }
    }

    private static void killGroup(Job job) {
        if(job.groupPid>1 && job.groupTerminator!=null)try{job.groupTerminator.accept(job.groupPid);}catch(Exception ignored){}
    }

    private void terminate(Job job) {
        job.terminated=true;killGroup(job);Process process=job.process;
        try { terminator.terminate(process); } catch (Exception ignored) {}
        process.destroy();
        if (process.isAlive()) process.destroyForcibly();
    }

    private static final class Job {
        final Process process;
        final java.util.function.IntConsumer groupTerminator;
        volatile boolean cancelled,terminated;
        volatile int groupPid=-1;
        Job(Process process,java.util.function.IntConsumer groupTerminator) { this.process = process;this.groupTerminator=groupTerminator; }
    }
}
