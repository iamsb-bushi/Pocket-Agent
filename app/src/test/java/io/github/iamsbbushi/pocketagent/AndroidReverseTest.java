package io.github.iamsbbushi.pocketagent;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;
import com.android.tools.smali.smali.Smali;
import com.android.tools.smali.smali.SmaliOptions;
import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcodes;
import jadx.api.JadxArgs;
import jadx.api.JadxDecompiler;
import jadx.plugins.input.dex.DexInputPlugin;
import static org.junit.Assert.*;
public class AndroidReverseTest {
 @Rule public TemporaryFolder temp=new TemporaryFolder();
 static final String HELLO=".class public Lprobe/Hello;\n.super Ljava/lang/Object;\n.method public static answer()I\n.registers 1\nconst/16 v0, 0x2a\nreturn v0\n.end method\n";
 @Test public void actualSmaliDexAndJadxProduceJava() throws Exception {
  File source=new File(temp.getRoot(),"Hello.smali");Files.write(source.toPath(),HELLO.getBytes(StandardCharsets.UTF_8));
  File dex=new File(temp.getRoot(),"classes.dex");SmaliOptions opts=new SmaliOptions();opts.jobs=1;opts.apiLevel=28;opts.outputDexFile=dex.getPath();assertTrue(Smali.assemble(opts,source.getPath()));
  assertEquals(1,DexFileFactory.loadDexFile(dex,Opcodes.getDefault()).getClasses().size());
  JadxArgs args=new JadxArgs();args.setInputFile(dex);args.setSkipResources(true);args.setThreadsCount(1);
  args.setPluginLoader(new jadx.api.plugins.loader.JadxPluginLoader(){public List<jadx.api.plugins.JadxPlugin> load(){return Collections.singletonList(new DexInputPlugin());}public void close(){}});
  try(JadxDecompiler jadx=new JadxDecompiler(args)){jadx.load();assertEquals(1,jadx.getClasses().size());String code=jadx.getClasses().get(0).getCode();assertTrue(code,code.contains("answer()"));assertTrue(code,code.contains("42"));assertEquals(0,jadx.getErrorsCount());}
 }
 @Test public void zipTraversalIsRejected() throws Exception {
  File bad=new File(temp.getRoot(),"bad.apk");try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(bad))){z.putNextEntry(new ZipEntry("../escape"));z.write(1);z.closeEntry();}
  assertThrows(IOException.class,()->AndroidReverseEngine.checkZip(bad));
 }
 @Test public void sizeLimitsAreRejected() throws Exception {
  File file=new File(temp.getRoot(),"plain");Files.write(file.toPath(),new byte[17]);assertThrows(IOException.class,()->AndroidReverseEngine.checkTree(file,16));
 }
 @Test public void realApktoolDecodesDexOnlyApk() throws Exception {
  File smali=new File(temp.getRoot(),"Hello.smali");Files.write(smali.toPath(),HELLO.getBytes(StandardCharsets.UTF_8));
  File dex=new File(temp.getRoot(),"classes.dex");SmaliOptions o=new SmaliOptions();o.jobs=1;o.outputDexFile=dex.getPath();assertTrue(Smali.assemble(o,smali.getPath()));
  File apk=new File(temp.getRoot(),"probe.apk");try(ZipOutputStream z=new ZipOutputStream(new FileOutputStream(apk))){z.putNextEntry(new ZipEntry("classes.dex"));Files.copy(dex.toPath(),z);z.closeEntry();}
  AndroidReverseEngine.checkZip(apk);brut.androlib.Config config=new brut.androlib.Config();config.setJobs(1);config.setFrameworkDirectory(new File(temp.getRoot(),"framework").getPath());
  File out=new File(temp.getRoot(),"decoded");new brut.androlib.ApkDecoder(new brut.directory.ExtFile(apk),config).decode(out);assertTrue(new File(out,"apktool.yml").isFile());assertTrue(new File(out,"smali/probe/Hello.smali").isFile());
 }
}
