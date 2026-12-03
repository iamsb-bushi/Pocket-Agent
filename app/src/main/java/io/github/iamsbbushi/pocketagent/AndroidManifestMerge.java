package io.github.iamsbbushi.pocketagent;

import com.android.manifmerger.ManifestMerger2;
import com.android.manifmerger.MergingReport;
import com.android.manifmerger.ManifestSystemProperty;
import com.android.utils.ILogger;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;

/** Official Google manifest merger, including providers, permissions and tools directives. */
final class AndroidManifestMerge {
    static File merge(File main,List<File> libraries,File output,String packageName,int min,int target,Map<String,Object> placeholders,java.io.Writer log) throws Exception {
        log.write("Manifest XML provider: explicit Xerces 2.12.0 via SDK-only factory call-site adapter\n");
        // Reject DOCTYPE / external entities before passing XML to the SDK merger.
        AndroidLibraries.parseXml(main);for(File library:libraries)AndroidLibraries.parseXml(library);
        ILogger logger=new ILogger(){
            private void write(String message,Object... args){try{log.write(String.format(Locale.ROOT,message,args)+"\n");}catch(Exception ignored){}}
            public void error(Throwable t,String message,Object... args){write(message,args);}
            public void warning(String message,Object... args){write(message,args);}
            public void info(String message,Object... args){}
            public void verbose(String message,Object... args){}
        };
        // PACKAGE override injects applicationId in this merger version. Supplying
        // it again creates duplicate ImmutableMap entries, even for the same value.
        Map<String,Object> values=new HashMap<>(placeholders);values.remove("applicationId");
        MergingReport report=ManifestMerger2.newMerger(main,logger,ManifestMerger2.MergeType.APPLICATION)
                .withFeatures(ManifestMerger2.Invoker.Feature.REMOVE_TOOLS_DECLARATIONS)
                .addLibraryManifests(libraries.toArray(new File[0])).setPlaceHolderValues(values)
                .setOverride(ManifestSystemProperty.Document.PACKAGE,packageName)
                .setOverride(ManifestSystemProperty.UsesSdk.MIN_SDK_VERSION,Integer.toString(min))
                .setOverride(ManifestSystemProperty.UsesSdk.TARGET_SDK_VERSION,Integer.toString(target)).merge();
        StringBuilder diagnostics=new StringBuilder();
        for(MergingReport.Record record:report.getLoggingRecords()){
            log.write(record.toString()+"\n");
            if(record.getSeverity()==MergingReport.Record.Severity.ERROR&&diagnostics.length()<4000)diagnostics.append(record.getMessage()).append('\n');
        }
        if(report.getResult().isError())throw new IOException("Android Manifest 合并失败: "+report.getReportString()+"\n"+diagnostics);
        String xml=report.getMergedDocument(MergingReport.MergedManifestKind.MERGED);
        if(xml==null)throw new IOException("Manifest merger 没有生成结果");Files.write(output.toPath(),xml.getBytes(StandardCharsets.UTF_8));return output;
    }
}
