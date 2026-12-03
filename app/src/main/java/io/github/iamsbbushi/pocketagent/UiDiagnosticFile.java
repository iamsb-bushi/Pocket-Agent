package io.github.iamsbbushi.pocketagent;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Private bounded diagnostics, never called by the main thread. No chat serialization. */
final class UiDiagnosticFile {
    static final int LIMIT=256*1024;
    private final File current,previous;
    UiDiagnosticFile(File folder){current=new File(folder,"ui-stalls.jsonl");previous=new File(folder,"ui-stalls.previous.jsonl");}
    synchronized void append(String json)throws IOException{
        byte[] data=(json+"\n").getBytes(StandardCharsets.UTF_8);
        if(data.length>LIMIT)throw new IOException("Diagnostic record too large");
        File parent=current.getParentFile();if(!parent.isDirectory()&&!parent.mkdirs())throw new IOException("Cannot create diagnostic directory");
        if(current.length()+data.length>LIMIT&&current.isFile())Files.move(current.toPath(),previous.toPath(),StandardCopyOption.REPLACE_EXISTING);
        try(FileOutputStream out=new FileOutputStream(current,true)){out.write(data);}
    }
}
