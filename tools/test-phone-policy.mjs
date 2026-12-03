import { test } from "node:test"
import assert from "node:assert/strict"
import fs from "node:fs"
import os from "node:os"
import path from "node:path"
import { authorize } from "../app/src/main/assets/phone-policy.mjs"
const project=fs.mkdtempSync(path.join(os.tmpdir(),"phone-policy-"))
const options={project,phone:false,workspace:false,search:true,memory:true}
test("network downloads require Work and online permission, with guarded relative output",()=>{
  const work={...options,workspace:true}
  assert.doesNotThrow(()=>authorize("network_download",{filePath:"downloads/library.aar"},work))
  assert.throws(()=>authorize("network_download",{filePath:"downloads/a"},options))
  assert.throws(()=>authorize("network_download",{filePath:"downloads/a"},{...work,search:false}))
  for(const filePath of ["../outside",".opencode/tools/network.ts","AGENTS.md","opencode.jsonc",".git/config",path.join(project,"absolute")])
    assert.throws(()=>authorize("network_download",{filePath},work))
  assert.throws(()=>authorize("network_unknown",{filePath:"downloads/a"},work))
})
test("native skill and management require enabled catalog without extra capabilities",()=>{
  const enabled={...options,skills:true,skillNames:["phone-check"]}
  assert.doesNotThrow(()=>authorize("skill",{name:"phone-check"},enabled))
  assert.doesNotThrow(()=>authorize("skills_save",{},enabled))
  assert.throws(()=>authorize("skill",{name:"unknown"},enabled))
  assert.throws(()=>authorize("skills_read",{}, {...enabled,skills:false}))
  assert.throws(()=>authorize("phone_shell",{},enabled))
  assert.throws(()=>authorize("bash",{},enabled))
  assert.throws(()=>authorize("read",{filePath:".opencode/skills/phone-check/SKILL.md"},enabled))
})
test("native search remains enabled without phone privileges",()=>{
  for(const t of ["read","grep","glob","websearch"]) assert.doesNotThrow(()=>authorize(t,{},options))
  assert.doesNotThrow(()=>authorize("webfetch",{url:"https://opencode.ai/docs/"},options))
})
test("chat blocks actions and phone-only mode does not enable Linux writes",()=>{
  for(const t of ["phone_shell","bash","edit","write","apply_patch"]) assert.throws(()=>authorize(t,{},options))
  assert.doesNotThrow(()=>authorize("phone_shell",{}, {...options,phone:true}))
  assert.throws(()=>authorize("bash",{workdir:project}, {...options,phone:true}))
  assert.doesNotThrow(()=>authorize("bash",{workdir:project},{...options,workspace:true}))
})
test("Work enables phone and coding tools together while retaining other controls",()=>{
  const work={...options,workspace:true,phone:false,skills:true,skillNames:["phone-check"]}
  for(const t of ["phone_get_capabilities","phone_read_screen","phone_click","phone_shell"])
    assert.doesNotThrow(()=>authorize(t,{},work))
  assert.doesNotThrow(()=>authorize("bash",{workdir:project},work))
  assert.doesNotThrow(()=>authorize("write",{filePath:"work.txt"},work))
  assert.doesNotThrow(()=>authorize("memory_remember",{},work))
  assert.doesNotThrow(()=>authorize("skill",{name:"phone-check"},work))
  assert.throws(()=>authorize("websearch",{}, {...work,search:false}))
  assert.throws(()=>authorize("memory_remember",{}, {...work,memory:false}))
  assert.throws(()=>authorize("skills_save",{}, {...work,skills:false}))
  assert.throws(()=>authorize("write",{filePath:".opencode/token"},work))
  assert.throws(()=>authorize("bash",{workdir:path.dirname(project)},work))
})
test("native Android compilation is workspace-scoped and requires Work, not phone permission",()=>{
  assert.doesNotThrow(()=>authorize("android_status",{},options))
  assert.doesNotThrow(()=>authorize("android_inspect_project",{project:"android-projects/demo"},options))
  for(const t of ["android_create_project","android_build","android_install_dependencies"]){
    assert.throws(()=>authorize(t,{project:"android-projects/demo"},options))
    assert.throws(()=>authorize(t,{project:"android-projects/demo"},{...options,phone:true}))
    assert.doesNotThrow(()=>authorize(t,{project:"android-projects/demo"},{...options,workspace:true}))
    for(const project of ["../outside",".opencode/config","AGENTS.md"])
      assert.throws(()=>authorize(t,{project},{...options,workspace:true}))
  }
  assert.throws(()=>authorize("android_unlisted",{}, {...options,workspace:true}))
})
test("disabled search and memory do not execute",()=>{
  assert.throws(()=>authorize("websearch",{}, {...options,search:false}))
  assert.throws(()=>authorize("memory_search",{}, {...options,memory:false}))
  assert.throws(()=>authorize("webfetch",{url:"file:///secret"},options))
})
test("text-only agents can OCR local images without obtaining phone control",()=>{
  const enabled={...options,ocr:true}
  assert.doesNotThrow(()=>authorize("vision_ocr_image",{filePath:"image.jpg"},enabled))
  assert.throws(()=>authorize("phone_ocr_screen",{},enabled))
  assert.doesNotThrow(()=>authorize("phone_ocr_screen",{}, {...enabled,workspace:true}))
  assert.throws(()=>authorize("phone_ocr_screen",{}, {...enabled,phone:true,ocr:false}))
  for(const name of ["../private.png",".opencode/token","opencode.jsonc"]) assert.throws(()=>authorize("vision_ocr_image",{filePath:name},enabled))
})
test("OCR disabled and undeclared vision tools stay blocked",()=>{
  assert.throws(()=>authorize("vision_ocr_image",{filePath:"image.jpg"},options))
  assert.throws(()=>authorize("vision_anything",{}, {...options,ocr:true}))
})
test("local code tools cannot traverse or read runtime metadata",()=>{
  for(const value of ["../secret",".opencode/token","AGENTS.md","opencode.jsonc"])
    assert.throws(()=>authorize("read",{filePath:value},options))
  assert.throws(()=>authorize("task",{},options))
})
test("workspace patch paths checked before execution",()=>{
  const enabled={...options,workspace:true}
  assert.doesNotThrow(()=>authorize("apply_patch",{patchText:"*** Add File: src/test.txt\n+ok"},enabled))
  assert.throws(()=>authorize("apply_patch",{patchText:"*** Add File: ../secret\n+bad"},enabled))
  assert.throws(()=>authorize("apply_patch",{patchText:"*** Update File: a\n*** Move to: ../secret"},enabled))
})
test("symlink escape denied",()=>{
  const other=fs.mkdtempSync(path.join(os.tmpdir(),"phone-outside-"));const link=path.join(project,"outside")
  try { fs.symlinkSync(other,link,process.platform==="win32"?"junction":"dir")
    assert.throws(()=>authorize("glob",{path:link},options))
  } finally {fs.rmSync(other,{recursive:true,force:true});fs.rmSync(link,{force:true,recursive:true})}
})
process.on("exit",()=>fs.rmSync(project,{recursive:true,force:true}))

test("local reverse tools are Work-only and workspace-bounded",()=>{
  const work={...options,workspace:true}
  assert.doesNotThrow(()=>authorize("android_reverse_status",{},work))
  for(const action of ["android_jadx","android_baksmali","android_smali","android_apktool_decode","android_apktool_build"]){
    assert.doesNotThrow(()=>authorize(action,{input:"sample.apk",output:"decoded"},work))
    assert.throws(()=>authorize(action,{input:"sample.apk",output:"decoded"},{...work,workspace:false}),/Work/)
    assert.throws(()=>authorize(action,{input:"../escape.apk",output:"decoded"},work),/outside/)
    assert.throws(()=>authorize(action,{input:"sample.apk",output:".opencode/pwn"},work),/read-only/)
    assert.throws(()=>authorize(action,{input:"sample.apk",output:""},work),/required/)
  }
})
