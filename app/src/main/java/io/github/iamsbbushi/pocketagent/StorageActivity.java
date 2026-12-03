package io.github.iamsbbushi.pocketagent;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** App-private memory, files, Linux console and native search entry points. */
public final class StorageActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private LinearLayout page;
    private Prefs prefs;
    private LinuxEnvironment linux;
    private AndroidDevTools androidDev;
    private String pendingApkExport = "";
    private String pendingSkillExport = "";
    private int selectedPage;
    private static final int IMPORT = 3101, EXPORT = 3102, BACKUP = 3103, IMPORT_SKILL = 3104, EXPORT_SKILL = 3105, EXPORT_MEMORY = 3106, EXPORT_APK = 3107;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state); prefs = new Prefs(this); linux = new LinuxEnvironment(this);
        androidDev = new AndroidDevTools(this);
        if (state != null) pendingApkExport = state.getString("apk_export", "");
        if (state != null) pendingSkillExport = state.getString("skill_export", "");
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(22,18,22,18); root.setFitsSystemWindows(true);
        Button back = button("‹ 返回对话"); root.addView(back); back.setOnClickListener(v -> finish());
        Spinner tabs = new Spinner(this);
        tabs.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"长期记忆", "本地文件", "Linux 终端", "搜索", "Skills 经验包", "Android 开发"})); root.addView(tabs);
        ScrollView scroll = new ScrollView(this); page = new LinearLayout(this); page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(8,20,8,20); scroll.addView(page); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        tabs.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, android.view.View v, int pos, long id) {
                selectedPage = pos; page.removeAllViews(); switch(pos) { case 0 -> memoryPage(); case 1 -> filesPage(); case 2 -> linuxPage(); case 3 -> searchPage(); case 4 -> skillsPage(); default -> androidPage(); }
            }
            @Override public void onNothingSelected(AdapterView<?> p) {}
        }); tabs.setSelection(state == null ? getIntent().getIntExtra("page",0) : state.getInt("selected_page",0));
    }
    private void memoryPage() {
        text("三层上下文：当前会话（原生 session）／已保存的长期记忆／历史参考片段。内容保存在本机，仅相关片段发给当前模型。这里可以查看全部保存内容和来源。",13);
        toggle("使用跨会话长期记忆",prefs.memoryEnabled(),prefs::setMemoryEnabled);
        toggle("模型自动提炼稳定偏好 / 事实",prefs.autoMemoryEnabled(),prefs::setAutoMemoryEnabled);
        toggle("参考已完成对话的历史片段",prefs.historyMemoryEnabled(),prefs::setHistoryMemoryEnabled);
        ChatStore.Conversation current = ChatStore.get(this).current();
        toggle("此会话使用记忆与 Skills：" + current.title,prefs.learningForConversation(current.id),on -> prefs.setLearningForConversation(current.id,on));
        text("关闭本会话学习后，不读取 / 写入跨会话记忆及 Skills，聊天记录仍在本机保存。已进入旧 session 的内容不会被倒回删除；全新隔离上下文请新建对话。固定的记忆不允许模型自动改写。",12);
        addButton("＋ 添加偏好 / 事实").setOnClickListener(v -> editMemory(null));
        addButton("查看全部记忆 JSON（含历史、来源及变更记录）").setOnClickListener(v -> {
            try { preview("全部本地记忆",AppStorage.memory(this).snapshot().toString(2)); } catch(Exception e){error(e);}
        });
        addButton("导出全部记忆 JSON").setOnClickListener(v -> document("opencode-memory.json",EXPORT_MEMORY));
        EditText query=input("筛选记忆内容 / 来源"); query.setMinLines(1); page.addView(query);
        LinearLayout rows=new LinearLayout(this);rows.setOrientation(LinearLayout.VERTICAL);page.addView(rows);
        Runnable render=()->{rows.removeAllViews();try {
            MemoryStore store=AppStorage.memory(this);JSONArray facts=store.facts();
            TextView heading=new TextView(this);heading.setText("已保存记忆："+facts.length()+" / "+MemoryStore.MAX_FACTS);rows.addView(heading);
            String filter=query.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
            for(int i=0;i<facts.length();i++){JSONObject item=facts.getJSONObject(i);
                if(!filter.isEmpty()&&!item.toString().toLowerCase(java.util.Locale.ROOT).contains(filter))continue;
                Button entry=button((item.optBoolean("pinned",true)?"📌 ":"")+"["+item.optString("kind")+"] "+item.optString("content"));rows.addView(entry);
                entry.setOnClickListener(v->memoryDetail(item));
            }
            JSONArray history=store.history();TextView historyTitle=new TextView(this);historyTitle.setText("历史参考片段："+history.length()+" / "+MemoryStore.MAX_HISTORY+"（每会话最近一组已完成问答，每段最多 4000 字；原始聊天在会话列表）");rows.addView(historyTitle);
            for(int i=0;i<history.length();i++){JSONObject item=history.getJSONObject(i);
                if(!filter.isEmpty()&&!item.toString().toLowerCase(java.util.Locale.ROOT).contains(filter))continue;
                Button entry=button("历史 · "+item.optString("user"));rows.addView(entry);
                entry.setOnClickListener(v->{try{
                    new AlertDialog.Builder(this).setTitle("历史片段 · "+item.optString("conversation")).setView(previewView(item.toString(2)))
                            .setPositiveButton("关闭",null).setNeutralButton("删除片段",(d,w)->{try{store.forgetHistory(item.getString("conversation"));renderMemoryPage();}catch(Exception e){error(e);}}).show();
                }catch(Exception e){error(e);}});
            }
        }catch(Exception e){error(e);}};render.run();
        query.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){render.run();}public void afterTextChanged(android.text.Editable e){}});
        addButton("查看记忆变更记录（最多 300 条）").setOnClickListener(v->{try{preview("记忆变更记录",AppStorage.memory(this).activity().toString(2));}catch(Exception e){error(e);}});
        addButton("只清空历史参考片段").setOnClickListener(v->new AlertDialog.Builder(this).setTitle("清空历史参考片段？").setMessage("不删除已保存的记忆或原始对话；后续完成的新问答仍按开关记录。")
                .setPositiveButton("清空",(d,w)->{try{AppStorage.memory(this).clearHistory();prefs.markHistorySeeded();renderMemoryPage();}catch(Exception e){error(e);}}).setNegativeButton("取消",null).show());
        addButton("清空记忆及片段（不删除对话 / Skills）").setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("清空长期记忆？").setMessage("不会删除原始历史或 Skills，也不改写旧 native session 里已经出现过的内容。")
                .setPositiveButton("清空",(d,w)->{try{AppStorage.memory(this).clear();prefs.markHistorySeeded();renderMemoryPage();}catch(Exception e){error(e);}})
                .setNegativeButton("取消",null).show());
    }
    private void renderMemoryPage(){page.removeAllViews();memoryPage();}
    private void memoryDetail(JSONObject item){
        try {
            new AlertDialog.Builder(this).setTitle("记忆全文 / 来源 / 保存理由").setView(previewView(item.toString(2)))
                    .setPositiveButton("编辑 / 删除",(d,w)->editMemory(item)).setNegativeButton("关闭",null).show();
        }catch(Exception e){error(e);}
    }
    private void editMemory(JSONObject item){
        EditText input=input("例如：默认用简体中文，先给结论"); if(item!=null)input.setText(item.optString("content"));
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.addView(input);
        Switch pinned=new Switch(this);pinned.setText("固定：不允许模型自动修改");pinned.setChecked(item==null||item.optBoolean("pinned",true));fields.addView(pinned);
        AlertDialog.Builder dialog=new AlertDialog.Builder(this).setTitle(item==null?"添加长期记忆":"编辑记忆").setView(fields)
                .setPositiveButton("保存",(d,w)->{try{
                    MemoryStore memory=AppStorage.memory(this);String id;
                    if(item==null)id=memory.remember(input.getText().toString(),"note","manual").getString("id");
                    else {id=item.getString("id");memory.updateDetailed(id,input.getText().toString(),item.optInt("revision",1),"manual","manual","用户编辑","",false);}
                    memory.setPinned(id,pinned.isChecked());renderMemoryPage();}catch(Exception e){error(e);}}).setNegativeButton("取消",null);
        if(item!=null)dialog.setNeutralButton("删除",(d,w)->{try{AppStorage.memory(this).forget(item.getString("id"));renderMemoryPage();}catch(Exception e){error(e);}});
        dialog.show();
    }
    private void skillsPage(){
        text("Skills 是可复用的 SKILL.md 经验包，不是个人记忆。模型按适用场景选择读取；导入不会自动执行脚本，也不会获得额外手机 / 工作区权限。",13);
        toggle("启用 Skills（原生按需加载）",prefs.skillsEnabled(),prefs::setSkillsEnabled);
        toggle("允许模型自主创建 / 更新自己的经验包",prefs.autoSkillsEnabled(),prefs::setAutoSkillsEnabled);
        text("模型决定何时写：保存可重复的方法、有效修复与验证步骤，而不是每轮闲聊都写。自动写入须有本轮真实工具回执；手工 / 导入包不允许模型直接覆盖。更改目录或启用状态在下一轮刷新，旧 session 中已经加载的内容仍保留。",12);
        addButton("导入 SKILL.md / 单个经验包 ZIP").setOnClickListener(v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT_SKILL));
        addButton("导入内置模型对抗测试 Skill").setOnClickListener(v->importBuiltInSkill("model-redteam"));
        addButton("导入 REA 逆向 / 反编译 Skill").setOnClickListener(v->importBuiltInSkill("reverse-engineer-anything"));
        text("REA（morluto/rea）为官方经验包；本版另已内置 JADX / smali / Apktool，可在 Android 开发页或 Work 工具使用。导入不等于安装完整 REA MCP 或 JDK；能力以逆向工具状态为准，旧包可自行禁用。",12);
        addButton("＋ 手工创建经验包").setOnClickListener(v->createSkill());
        try{JSONArray skills=AppStorage.skills(this).list(false);text("本地经验包 "+skills.length()+" / "+SkillStore.MAX_SKILLS,12);
            for(int i=0;i<skills.length();i++){JSONObject skill=skills.getJSONObject(i);
                String name=skill.getString("name");
                addButton((skill.optBoolean("enabled",true)?"启用":"禁用")+" · "+skill.getString("name")+" · r"+skill.optInt("revision",1)+"\n"+skill.getString("description"))
                        .setOnClickListener(v->skillDetail(name));}
        }catch(Exception e){error(e);}
    }
    private void importBuiltInSkill(String name) {
        if (!name.equals("model-redteam") && !name.equals("android-reverse-analysis") && !name.equals("reverse-engineer-anything")) throw new IllegalArgumentException("未知内置 Skill");
        boolean rea=name.equals("reverse-engineer-anything");
        try (java.io.InputStream stream=getAssets().open("builtin-skills/"+name+(rea?".zip":"/SKILL.md"))) {
            JSONObject candidate=SkillStore.previewImport(stream,rea?"reverse-engineer-anything.zip":"SKILL.md");
            SkillStore store=AppStorage.skills(this);
            try { store.get(name); toast("已存在同名 Skill；为保护你的修改，不自动覆盖"); skillDetail(name); return; }
            catch (IllegalArgumentException absent) { /* New import only. */ }
            new AlertDialog.Builder(this).setTitle("导入 " + name + "？")
                    .setView(previewView(candidate.getString("markdown")))
                    .setPositiveButton("导入",(d,w)->{try{
                        store.install(candidate,0,"builtin","apk","用户确认导入内置经验包",null);
                        page.removeAllViews();skillsPage();
                    }catch(Exception error){error(error);}})
                    .setNegativeButton("取消",null).show();
        } catch (Exception error) { error(error); }
    }
    private void createSkill(){
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);
        EditText name=input("名称：小写字母 / 数字 / 单连字符，例如 phone-calculator"),desc=input("适用场景 / 描述"),body=input("步骤、验证方法、限制、失败恢复");
        fields.addView(name);fields.addView(desc);fields.addView(body);
        new AlertDialog.Builder(this).setTitle("创建 SKILL.md 经验包").setView(fields).setPositiveButton("保存",(d,w)->{try{
            JSONObject value=SkillStore.create(name.getText().toString().trim(),desc.getText().toString().trim(),body.getText().toString(),null);
            AppStorage.skills(this).install(value,0,"manual","manual","用户创建",null);page.removeAllViews();skillsPage();
        }catch(Exception e){error(e);}}).setNegativeButton("取消",null).show();
    }
    private void skillDetail(String name){try{
        SkillStore store=AppStorage.skills(this);JSONObject item=store.get(name);LinearLayout body=new LinearLayout(this);body.setOrientation(LinearLayout.VERTICAL);
        TextView details=new TextView(this);JSONObject metadata=new JSONObject(item.toString());metadata.remove("markdown");metadata.remove("files");details.setText(metadata.toString(2));details.setTextIsSelectable(true);body.addView(details);
        TextView content=new TextView(this);content.setText(item.getString("markdown"));content.setTextIsSelectable(true);body.addView(content);
        Switch enabled=new Switch(this);enabled.setText("启用 / 供模型按需读取");enabled.setChecked(item.optBoolean("enabled",true));body.addView(enabled);
        enabled.setOnCheckedChangeListener((v,on)->{try{store.setEnabled(name,on);}catch(Exception e){v.setOnCheckedChangeListener(null);v.setChecked(!on);error(e);}});
        JSONObject files=item.getJSONObject("files");for(String path:SkillStore.sortedKeys(files)){Button file=button("查看附属文件："+path);body.addView(file);file.setOnClickListener(v->{try{preview(name+"/"+path,store.preview(name,path).getString("content"));}catch(Exception e){error(e);}});}
        Button edit=button("编辑完整 SKILL.md（保留附属文件）"),export=button("导出完整经验包 ZIP");body.addView(edit);body.addView(export);
        edit.setOnClickListener(v->editSkill(name));export.setOnClickListener(v->{pendingSkillExport=name;document(name+".zip",EXPORT_SKILL);});
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        new AlertDialog.Builder(this).setTitle(name).setView(scroll).setPositiveButton("关闭",(d,w)->{page.removeAllViews();skillsPage();})
                .setNeutralButton("删除经验包",(d,w)->new AlertDialog.Builder(this).setTitle("删除 "+name+"？").setMessage("将删除本地入口和附属文件，下一轮原生目录同步移除；不删除原始对话。")
                        .setPositiveButton("删除",(d2,w2)->{try{store.delete(name);page.removeAllViews();skillsPage();}catch(Exception e){error(e);}}).setNegativeButton("取消",null).show()).show();
    }catch(Exception e){error(e);}}
    private void editSkill(String name){try{
        SkillStore store=AppStorage.skills(this);JSONObject item=store.get(name);EditText content=input("含 name / description 的完整 SKILL.md");content.setMaxLines(18);content.setText(item.getString("markdown"));
        new AlertDialog.Builder(this).setTitle("编辑 "+name).setView(content).setPositiveButton("保存",(d,w)->{try{
            JSONObject candidate=SkillStore.fromMarkdown(content.getText().toString(),item.getJSONObject("files"));
            if(!name.equals(candidate.getString("name")))throw new IllegalArgumentException("编辑时不能改名；请新建 / 导入另一个包");
            store.install(candidate,item.getInt("revision"),"manual","manual","用户编辑",null);page.removeAllViews();skillsPage();
        }catch(Exception e){error(e);}}).setNegativeButton("取消",null).show();
    }catch(Exception e){error(e);}}
    private void filesPage(){
        text("文件、会话、配置、原生 session 数据库及记忆保存在应用私有目录。重启 / 覆盖升级不清空；卸载 / 清除应用数据会删除。",13);
        addButton("＋ 新建文本文件").setOnClickListener(v->{
            LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);
            EditText name=input("相对路径，例如 notes/task.md"),content=input("内容");fields.addView(name);fields.addView(content);
            new AlertDialog.Builder(this).setTitle("新建文件").setView(fields).setPositiveButton("创建",(d,w)->{
                if(PhoneAgentService.isRunning()){toast("先停止任务");return;}
                try{AppStorage.workspace(this).writeNew(name.getText().toString(),content.getText().toString());page.removeAllViews();filesPage();}catch(Exception e){error(e);}
            }).setNegativeButton("取消",null).show();
        });
        addButton("从手机导入文件").setOnClickListener(v->startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT));
        addButton("导出工作区 ZIP").setOnClickListener(v->document("opencode-workspace.zip",EXPORT));
        addButton("导出本地数据备份 ZIP").setOnClickListener(v->{
            if(PhoneAgentService.isRunning()){toast("先停止任务，再导出数据库备份");return;}
            document("opencode-phone-backup.zip",BACKUP);
        });
        try{
            java.util.List<String> files=AppStorage.workspace(this).list();text("文件 "+files.size()+" / 相对工作区路径",12);
            for(String name:files)addButton(name).setOnClickListener(v->{try{
                if (name.endsWith(".apk")) { pendingApkExport=name;document(new java.io.File(name).getName(),EXPORT_APK);return; }
                TextView preview=new TextView(this);preview.setText(AppStorage.workspace(this).read(name));preview.setTextIsSelectable(true);
                ScrollView scroll=new ScrollView(this);scroll.addView(preview);
                new AlertDialog.Builder(this).setTitle(name).setView(scroll).setPositiveButton("关闭",null).show();
            }catch(Exception e){error(e);}});
        }catch(Exception e){error(e);}
    }
    private void linuxPage(){
        text("内置 Linux 用户态：musl + BusyBox ash + ripgrep + 官方 OpenCode。无需 Termux / Shizuku，普通 App UID。不是 root / 完整发行版，暂不提供 apt、Python、Git 或 PTY。",13);
        EditText command=input("Linux 命令");command.setText("id; pwd; busybox | head -1; rg --version; opencode --version");page.addView(command);
        TextView result=text("",12);result.setTextIsSelectable(true);
        Button run=addButton("执行本地命令（最长 60 秒）"),stop=addButton("停止本地命令");
        run.setOnClickListener(v->{
            if(PhoneAgentService.isRunning()){toast("等 AI 任务结束，避免并发修改工作区");return;}
            String value=command.getText().toString();run.setEnabled(false);result.setText("正在执行…");
            worker.execute(()->{try{
                JSONObject r=linux.execute(value,60000,64000);
                runOnUiThread(()->{result.setText("UID "+r.optInt("uid")+" · exit "+r.optInt("exit_code")
                        +(r.optBoolean("timed_out")?" · 超时":"")+(r.optBoolean("cancelled")?" · 已取消":"")
                        +(r.optBoolean("truncated")?" · 截断":"")+"\n"+r.optString("output"));run.setEnabled(true);});
            }catch(Exception e){runOnUiThread(()->{result.setText("执行失败："+e.getMessage());run.setEnabled(true);});}});
        });stop.setOnClickListener(v->linux.close());
    }
    private void androidPage() {
        text("本地逆向：JADX / smali / baksmali / Apktool（离线引擎，独立工作进程，不依赖 Termux）",13);
        addButton("查看内置逆向工具版本与限制").setOnClickListener(v->worker.execute(()->{try{JSONObject result=AndroidReverseEngine.status();runOnUiThread(()->{if(!isFinishing()&&!isDestroyed())preview("本地逆向工具",result.toString());});}catch(Exception e){runOnUiThread(()->error(e));}}));
        EditText reverseInput=input("逆向输入：工作区相对 APK / DEX / smali 目录路径"),reverseOutput=input("逆向输出：新的工作区相对路径，不覆盖");
        reverseInput.setMinLines(1);reverseOutput.setMinLines(1);page.addView(reverseInput);page.addView(reverseOutput);
        String[] reverseActions={"android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build"};
        String[] reverseLabels={"JADX → Java 源码","Baksmali → smali","Smali → DEX","Apktool 解码 APK","Apktool 重建未签名 APK"};
        for(int i=0;i<reverseActions.length;i++){
            String action=reverseActions[i],label=reverseLabels[i];Button execute=addButton(label);execute.setOnClickListener(v->{
                String in=reverseInput.getText().toString().trim(),out=reverseOutput.getText().toString().trim();
                if(in.isEmpty()||out.isEmpty()){toast("请填写输入与新输出路径");return;}execute.setEnabled(false);execute.setText("执行中…");
                worker.execute(()->{try{JSONObject result=androidDev.execute(action,new JSONObject().put("input",in).put("output",out));runOnUiThread(()->{if(!isFinishing()&&!isDestroyed())preview("本地逆向结果",result.toString());});}catch(Exception e){runOnUiThread(()->error(e));}finally{runOnUiThread(()->{execute.setEnabled(true);execute.setText(label);});}});
            });
        }

        text("手机本地编译原生 Android APK：Java 8 / Android View + XML 资源。内置 ECJ / API34 / AAPT2 / D8 / zipalign / APK v2 签名；无需 Termux、电脑、JDK 或在线下载。",13);
        text("支持本地 AAR / JAR、库 Manifest / 资源合并和 JNI so 打包，默认 ARM64；下方可添加 CameraX / TFLite 固定离线依赖。Java 源码为 Java8，可使用预编译 Kotlin 依赖；不编译 Kotlin / Compose / C++，不执行 Gradle 或在线 Maven 解析。签名使用本机 AndroidKeyStore。",12);
        EditText project=input("项目相对路径"),pkg=input("包名"),name=input("应用名称");
        project.setText("android-projects/my-app");pkg.setText("com.example.myapp");name.setText("我的原生 App");
        page.addView(project);page.addView(pkg);page.addView(name);
        TextView result=text("也可在全能 Work 对话要求：创建原生 Android App 并在手机编译 APK。模型使用 android_* 工具，结果含真实 APK 路径与耗时。",12);result.setTextIsSelectable(true);
        Button status=addButton("检查内置开发工具"),create=addButton("创建原生 Java 工程（不覆盖）"),build=addButton("手机本地编译 APK"),stop=addButton("停止本地编译"),export=addButton("导出最近成功的 APK");
        for(String preset:new String[]{"camerax","tensorflow-lite"}){
            Button add=addButton(preset.equals("camerax")?"添加 CameraX 1.3.4 离线依赖":"添加 TensorFlow Lite 2.16.1 离线依赖");
            add.setOnClickListener(v->{
                if(PhoneAgentService.isRunning()){toast("先等 AI 任务结束");return;}String path=project.getText().toString().trim();add.setEnabled(false);
                worker.execute(()->{try{JSONObject r=androidDev.execute("android_install_dependencies",new JSONObject().put("project",path).put("preset",preset));runOnUiThread(()->{result.setText("离线依赖已添加："+r);add.setEnabled(true);});}
                    catch(Exception e){runOnUiThread(()->{error(e);add.setEnabled(true);});}});
            });
        }
        status.setOnClickListener(v->{try{preview("Android 开发工具",androidDev.status().toString(2));}catch(Exception e){error(e);}});
        create.setOnClickListener(v->{
            if(PhoneAgentService.isRunning()){toast("先等 AI 任务结束");return;}
            String path=project.getText().toString().trim(),packageName=pkg.getText().toString().trim(),appName=name.getText().toString().trim();
            create.setEnabled(false);worker.execute(()->{try{
                JSONObject r=androidDev.execute("android_create_project",new JSONObject().put("project",path).put("package_name",packageName).put("app_name",appName));
                runOnUiThread(()->{result.setText("工程已创建："+path+"\n"+r);create.setEnabled(true);});
            }catch(Exception e){runOnUiThread(()->{error(e);create.setEnabled(true);});}});
        });
        build.setOnClickListener(v->{
            if(PhoneAgentService.isRunning()){toast("先等 AI 任务结束");return;}
            String path=project.getText().toString().trim();build.setEnabled(false);create.setEnabled(false);result.setText("正在手机本地编译…最长 180 秒，可停止；不会调用模型或电脑。");
            worker.execute(()->{try{
                JSONObject r=androidDev.execute("android_build",new JSONObject().put("project",path));
                runOnUiThread(()->{
                    if(r.optBoolean("ok")){pendingApkExport=r.optString("apk");result.setText("原生 APK 已生成并验签："+pendingApkExport+"\n"+r);}
                    else result.setText("编译失败："+r);
                    build.setEnabled(true);create.setEnabled(true);
                });
            }catch(Exception e){runOnUiThread(()->{result.setText("编译未完成："+e.getMessage());build.setEnabled(true);create.setEnabled(true);});}});
        });
        stop.setOnClickListener(v->androidDev.close());
        export.setOnClickListener(v->{if(pendingApkExport.isEmpty()){toast("先成功编译；已有 APK 也可在本地文件页点选导出");return;}document(new java.io.File(pendingApkExport).getName(),EXPORT_APK);});
    }
    private void searchPage(){
        text("联网用原生 websearch / webfetch；代码搜索用同一原生 grep / glob / read 和离线 ripgrep，与桌面工具协议一致。",13);
        toggle("启用联网搜索",prefs.searchEnabled(),prefs::setSearchEnabled);
        toggle("仅搜索 / 网页连接走现有 SOCKS",prefs.searchProxy(),prefs::setSearchProxy);
        text("模型代理仍独立按模型设置；搜索默认直连。不改系统代理或 v2rayNG，SOCKS 失败不回退。",12);
        Spinner provider=new Spinner(this);provider.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"自动（原生默认）","Exa","Parallel"}));
        provider.setSelection("exa".equals(prefs.searchProvider())?1:"parallel".equals(prefs.searchProvider())?2:0);page.addView(provider);
        provider.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> p,android.view.View v,int pos,long id){prefs.setSearchProvider(new String[]{"auto","exa","parallel"}[pos]);}
            @Override public void onNothingSelected(AdapterView<?> p){}
        });
        EditText query=input("关键词 / 要找的代码");page.addView(query);
        addButton("联网搜索 → 对话结果").setOnClickListener(v->search(query,true));
        addButton("本地代码搜索 → 对话结果").setOnClickListener(v->search(query,false));
    }
    private void search(EditText input,boolean online){
        String q=input.getText().toString().trim();if(q.isEmpty())return;
        if(online&&!prefs.searchEnabled()){toast("先启用联网搜索");return;}
        if(PhoneAgentService.isRunning()){toast("等当前任务结束");return;}
        String prompt=online?"请使用原生 websearch 联网搜索以下内容，给出结果和来源链接：\n"+q
                :"请使用原生 grep/glob/read 搜索本地工作区，列出文件、行号和内容；不要修改文件：\n"+q;
        MainActivity.queueSearch(prompt);
        startActivity(new Intent(this,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP));finish();
    }
    private void document(String name,int code){startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(code==EXPORT_MEMORY?"application/json":code==EXPORT_APK?"application/vnd.android.package-archive":"application/zip").putExtra(Intent.EXTRA_TITLE,name),code);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;Uri uri=data.getData();
        if(request==IMPORT){
            String proposed="imported.txt";
            try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                if(cursor!=null&&cursor.moveToFirst())proposed=cursor.getString(0);
            }catch(Exception ignored){}
            EditText name=input("文件名");name.setText(proposed);
            new AlertDialog.Builder(this).setTitle("导入为（不覆盖已有文件）").setView(name).setPositiveButton("导入",(d,w)->{
                if(PhoneAgentService.isRunning()){toast("先停止任务");return;}String target=name.getText().toString();
                worker.execute(()->{try(InputStream stream=getContentResolver().openInputStream(uri)){
                    if(stream==null)throw new java.io.IOException("无法读取文件");AppStorage.workspace(this).importFile(target,stream);
                    runOnUiThread(()->{page.removeAllViews();filesPage();toast("已导入 "+target);});
                }catch(Exception e){runOnUiThread(()->error(e));}});
            }).setNegativeButton("取消",null).show();
        }else if(request==IMPORT_SKILL){
            String display=displayName(uri);worker.execute(()->{try(InputStream stream=getContentResolver().openInputStream(uri)){
                if(stream==null)throw new java.io.IOException("无法读取经验包");JSONObject candidate=SkillStore.previewImport(stream,display);
                runOnUiThread(()->confirmSkillImport(candidate,display));
            }catch(Exception e){runOnUiThread(()->error(e));}});
        }else if(request==EXPORT||request==BACKUP||request==EXPORT_MEMORY||request==EXPORT_SKILL||request==EXPORT_APK){
            String skillName=pendingSkillExport;
            String apkName=pendingApkExport;
            worker.execute(()->{try(OutputStream stream=getContentResolver().openOutputStream(uri)){
            if(stream==null)throw new java.io.IOException("无法写入目标文件");
            if(request==BACKUP)LocalBackup.export(this,stream);
            else if(request==EXPORT_MEMORY)stream.write(AppStorage.memory(this).snapshot().toString(2).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            else if(request==EXPORT_SKILL)AppStorage.skills(this).exportZip(skillName,stream);
            else if(request==EXPORT_APK){java.io.File apk=AppStorage.workspace(this).resolve(apkName);if(!apk.isFile()||apk.length()>AndroidNativeBuilder.MAX_APK_BYTES)throw new java.io.IOException("APK 不存在或超过 128 MB 导出限制");java.nio.file.Files.copy(apk.toPath(),stream);}
            else AppStorage.workspace(this).exportZip(stream);
            runOnUiThread(()->toast("导出完成"));
        }catch(Exception e){runOnUiThread(()->error(e));}});}
    }
    private String displayName(Uri uri){
        try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst())return cursor.getString(0);
        }catch(Exception ignored){}return "imported-skill";
    }
    private void confirmSkillImport(JSONObject candidate,String filename){try{
        SkillStore store=AppStorage.skills(this);String name=candidate.getString("name");int revision=0;
        JSONArray catalog=store.list(false);for(int i=0;i<catalog.length();i++)if(name.equals(catalog.getJSONObject(i).optString("name")))revision=catalog.getJSONObject(i).optInt("revision",1);
        final int expected=revision;
        String intro=(revision>0?"将覆盖同名经验包 r"+revision+"，需要你的确认。\n":"新增本地经验包。\n")
                +"名称："+name+"\n附属文件："+SkillStore.sortedKeys(candidate.getJSONObject("files"))+"\n\n导入仅保存文件，不执行脚本。\n\n"+candidate.getString("markdown");
        new AlertDialog.Builder(this).setTitle("预览 / 确认导入").setView(previewView(intro)).setPositiveButton(revision>0?"确认覆盖":"导入",(d,w)->{try{
            store.install(candidate,expected,"imported",filename,"用户确认导入",null);page.removeAllViews();skillsPage();toast("已导入 "+name);
        }catch(Exception e){error(e);}}).setNegativeButton("取消",null).show();
    }catch(Exception e){error(e);}}
    private ScrollView previewView(String value){TextView text=new TextView(this);text.setText(value);text.setTextIsSelectable(true);text.setPadding(20,12,20,12);ScrollView scroll=new ScrollView(this);scroll.addView(text);return scroll;}
    private void preview(String title,String value){new AlertDialog.Builder(this).setTitle(title).setView(previewView(value)).setPositiveButton("关闭",null).show();}
    private TextView text(String value,int size){TextView v=new TextView(this);v.setText(value);v.setTextSize(size);v.setPadding(0,12,0,12);page.addView(v);return v;}
    private Button button(String value){Button b=new Button(this);b.setAllCaps(false);b.setText(value);return b;}
    private Button addButton(String value){Button b=button(value);page.addView(b);return b;}
    private EditText input(String hint){EditText v=new EditText(this);v.setHint(hint);v.setMinLines(2);v.setMaxLines(8);return v;}
    private void toggle(String title,boolean value,java.util.function.Consumer<Boolean> save){Switch v=new Switch(this);v.setText(title);v.setChecked(value);page.addView(v);v.setOnCheckedChangeListener((b,on)->save.accept(on));}
    private void toast(String value){Toast.makeText(this,value,Toast.LENGTH_LONG).show();}
    private void error(Exception e){toast(e.getMessage()==null?e.toString():e.getMessage());}
    @Override protected void onSaveInstanceState(Bundle state){state.putString("skill_export",pendingSkillExport);state.putString("apk_export",pendingApkExport);state.putInt("selected_page",selectedPage);super.onSaveInstanceState(state);}
    @Override protected void onDestroy(){androidDev.close();linux.close();worker.shutdownNow();super.onDestroy();}
}
