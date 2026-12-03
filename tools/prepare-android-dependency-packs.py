"""Freeze official CameraX/TFLite runtime artifacts into offline phone build packs.

Only resolves dependencies on the host; it never compiles user application code.
Requires the same JBR/SDK and Gradle wrapper as build-windows.ps1.
"""
import hashlib
import json
import os
import pathlib
import shutil
import subprocess
import zipfile
import urllib.request
import urllib.parse

ROOT = pathlib.Path(__file__).resolve().parents[1]
STAGE = pathlib.Path('D:/CodexBuild/opencode-aar-pack-resolver')
assert STAGE.resolve().as_posix().lower().startswith('d:/codexbuild/')
STAGE.mkdir(parents=True, exist_ok=True)
for name in ['gradlew.bat', 'gradlew']:
    shutil.copy2(ROOT / name, STAGE / name)
shutil.copytree(ROOT / 'gradle', STAGE / 'gradle', dirs_exist_ok=True)
(STAGE / 'settings.gradle').write_text('''pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
rootProject.name = 'OfflineAndroidDependencyPacks'
''', encoding='utf8')
(STAGE / 'local.properties').write_text('sdk.dir=D\\:/Android/Sdk\n', encoding='ascii')
(STAGE / 'gradle.properties').write_text('org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8\nandroid.useAndroidX=true\n', encoding='ascii')
(STAGE / 'build.gradle').write_text('''plugins { id 'com.android.application' version '9.4.1' }
android {
 namespace 'com.example.dependencyresolver'
 compileSdk 34
 defaultConfig { minSdk 26; targetSdk 34 }
 flavorDimensions += 'pack'
 productFlavors { camera { dimension 'pack' }; tflite { dimension 'pack' } }
}
dependencies {
 cameraImplementation 'androidx.camera:camera-core:1.3.4'
 cameraImplementation 'androidx.camera:camera-camera2:1.3.4'
 cameraImplementation 'androidx.camera:camera-lifecycle:1.3.4'
 cameraImplementation 'androidx.camera:camera-view:1.3.4'
 tfliteImplementation 'org.tensorflow:tensorflow-lite:2.16.1'
}
tasks.register('exportPacks') {
 doLast {
  def result = [:]
  ['camerax': 'cameraDebugRuntimeClasspath', 'tensorflow-lite': 'tfliteDebugRuntimeClasspath'].each { preset, config ->
   result[preset] = configurations.getByName(config).resolvedConfiguration.resolvedArtifacts.collect { a ->
    def id = a.moduleVersion.id
    def filename = "${id.group}.${id.name}-${id.version}.${a.extension}"
    def folder = file("export/${preset}"); folder.mkdirs()
    java.nio.file.Files.copy(a.file.toPath(), new File(folder, filename).toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    [coordinate: "${id.group}:${id.name}:${id.version}", file: filename]
   }.sort { it.coordinate }
  }
  file('export/artifacts.json').text = groovy.json.JsonOutput.prettyPrint(groovy.json.JsonOutput.toJson(result))
 }
}
''', encoding='utf8')
env = dict(os.environ, JAVA_HOME='C:/Program Files/Android/Android Studio/jbr')
# Java doesn't inherit HTTP_PROXY automatically. Apply the existing host proxy to
# this resolver process only; never modify Windows/Android proxy settings.
proxy = urllib.parse.urlparse(urllib.request.getproxies().get('https', ''))
if proxy.hostname and not proxy.username and proxy.scheme in ('http', 'https'):
    env['JAVA_TOOL_OPTIONS'] = env.get('JAVA_TOOL_OPTIONS', '') + ''.join(
        f' -D{scheme}.proxyHost={proxy.hostname} -D{scheme}.proxyPort={proxy.port or 80}' for scheme in ('http', 'https'))
subprocess.run([str(STAGE / 'gradlew.bat'), 'exportPacks', '--no-daemon'], cwd=STAGE, env=env, check=True)
resolved = json.loads((STAGE / 'export/artifacts.json').read_text(encoding='utf8'))
destination = ROOT / 'app/src/main/assets/android-deps'
destination.mkdir(parents=True, exist_ok=True)
catalog = {'format': 1, 'compile_sdk': 34, 'presets': {}}
for preset, items in resolved.items():
    path = destination / (preset + '.zip')
    for item in items:
        data = (STAGE / 'export' / preset / item['file']).read_bytes()
        item['bytes'] = len(data)
        item['sha256'] = hashlib.sha256(data).hexdigest()
        group, name, version = item['coordinate'].split(':')
        repository = 'https://dl.google.com/dl/android/maven2/' if group.startswith('androidx.') else 'https://repo.maven.apache.org/maven2/'
        item['url'] = repository + group.replace('.', '/') + f'/{name}/{version}/{name}-{version}.' + item['file'].rsplit('.', 1)[1]
    lock = {'format': 1, 'preset': preset, 'artifacts': items}
    with zipfile.ZipFile(path, 'w', compression=zipfile.ZIP_STORED) as archive:
        archive.writestr('dependency-lock.json', json.dumps(lock, ensure_ascii=False, indent=2).encode())
        for item in items:
            archive.write(STAGE / 'export' / preset / item['file'], 'libs/' + item['file'])
    catalog['presets'][preset] = {'asset': preset + '.zip', 'sha256': hashlib.sha256(path.read_bytes()).hexdigest(), 'bytes': path.stat().st_size, 'artifacts': items}
    print(preset, len(items), 'artifacts', path.stat().st_size, 'bytes', flush=True)
(destination / 'catalog.json').write_text(json.dumps(catalog, ensure_ascii=False, indent=2) + '\n', encoding='utf8')
notices = '# Offline Android dependency packs\n\nGenerated from official Google Maven / Maven Central artifacts, no source modifications. Original artifact license notices are retained inside the ZIPs. Copyright their respective Android Open Source Project, Google, TensorFlow and JetBrains contributors; Apache-2.0 license text is included alongside this file.\n'
for preset, value in catalog['presets'].items():
    notices += '\n## ' + preset + '\n' + '\n'.join('- ' + v['coordinate'] + ': ' + v['url'] for v in value['artifacts']) + '\n'
(destination / 'NOTICE.md').write_text(notices, encoding='utf8')
