import com.android.build.api.instrumentation.AsmClassVisitorFactory
import com.android.build.api.instrumentation.ClassContext
import com.android.build.api.instrumentation.ClassData
import com.android.build.api.instrumentation.InstrumentationParameters
import com.android.build.api.instrumentation.InstrumentationScope
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import java.security.MessageDigest

plugins {
    id("com.android.application")
}

// Adapt SDK XML helpers and JADX secure XML factory; preserve parser security checks. Android's no-arg JAXP factories ignore
// provider properties and return Harmony, whose setXIncludeAware(false) throws.
// Merger logic, dependency artifacts and all OpenCode/phone native code stay intact.
abstract class AndroidSdkXmlFactories : AsmClassVisitorFactory<InstrumentationParameters.None> {
    override fun isInstrumentable(classData: ClassData): Boolean =
        classData.className in setOf("com.android.utils.PositionXmlParser", "com.android.utils.XmlUtils", "jadx.api.security.impl.JadxSecurity\$SecureDBFHolder")

    override fun createClassVisitor(classContext: ClassContext, nextClassVisitor: ClassVisitor): ClassVisitor =
        object : ClassVisitor(Opcodes.ASM9, nextClassVisitor) {
            override fun visitMethod(access: Int, name: String?, descriptor: String?, signature: String?, exceptions: Array<out String>?): MethodVisitor {
                val next = super.visitMethod(access, name, descriptor, signature, exceptions)
                return object : MethodVisitor(Opcodes.ASM9, next) {
                    override fun visitMethodInsn(opcode: Int, owner: String, methodName: String, methodDescriptor: String, isInterface: Boolean) {
                        val replacement = when (owner) {
                            "javax/xml/parsers/SAXParserFactory" -> "saxFactory"
                            "javax/xml/parsers/DocumentBuilderFactory" -> "documentFactory"
                            else -> null
                        }
                        if (opcode == Opcodes.INVOKESTATIC && methodName == "newInstance" && methodDescriptor.startsWith("()") && replacement != null) {
                            super.visitMethodInsn(opcode, "io/github/iamsbbushi/pocketagent/AndroidXmlFactories", replacement, methodDescriptor, false)
                        } else super.visitMethodInsn(opcode, owner, methodName, methodDescriptor, isInterface)
                    }
                }
            }
        }
}

androidComponents {
    onVariants(selector().all()) { variant ->
        variant.instrumentation.transformClassesWith(AndroidSdkXmlFactories::class.java, InstrumentationScope.ALL) {}
    }
}

android {
    namespace = "io.github.iamsbbushi.pocketagent"
    compileSdk = 36

    defaultConfig {
        applicationId = "io.github.iamsbbushi.pocketagent"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        aidl = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("META-INF/LICENSE*", "META-INF/NOTICE*", "META-INF/DEPENDENCIES", "META-INF/*.SF", "META-INF/*.RSA", "META-INF/*.DSA",
            "prebuilt/linux/**", "prebuilt/windows/**", "prebuilt/macosx/**", "xsd/catalog.xml", "META-INF/versions/9/OSGI-INF/MANIFEST.MF") // SDK Manager catalogs are not used by the local manifest merger.
        resources.merges += setOf("NOTICE", "META-INF/AL2.0", "META-INF/LGPL2.1", "META-INF/services/jadx.api.plugins.JadxPlugin")
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
}

dependencies {
    // Actual embedded reverse-engineering engines; no PC/Termux runtime dependency.
    implementation("io.github.skylot:jadx-core:1.5.1")
    implementation("io.github.skylot:jadx-dex-input:1.5.1")
    implementation("org.apktool:apktool-lib:2.11.1")
    implementation("com.android.tools.smali:smali:3.0.9")
    implementation("com.android.tools.smali:smali-baksmali:3.0.9")
    implementation("org.slf4j:slf4j-simple:2.0.16")
    implementation("com.google.guava:guava:33.4.0-jre") {
        // SDK ManifestMerger was compiled against Supplier extends java.util.function.Supplier.
        // Guava's Android variant breaks that binary contract (covered by merger regressions).
        attributes { attribute(org.gradle.api.attributes.java.TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
            objects.named(org.gradle.api.attributes.java.TargetJvmEnvironment.STANDARD_JVM)) }
    }
    // Shared JSON helper required by bundled Android tooling dependencies.
    implementation("com.google.code.gson:gson:2.11.0")
    implementation(files("libs/ecj-3.18.0.jar", "libs/r8-8.2.47.jar"))
    implementation("com.android.tools.build:apksig:8.2.2")
    implementation("com.android.tools.build:manifest-merger:31.2.2") {
        // SDK transitive JAXB pulls two identical javax.activation APIs. Keep the
        // complete com.sun.activation implementation, not both class definitions.
        exclude(group = "jakarta.activation", module = "jakarta.activation-api")
    }
    implementation("com.android.tools:common:31.2.2")
    implementation("xerces:xercesImpl:2.12.0")
    implementation("androidx.annotation:annotation:1.9.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

// kxml2 already contains the XML Pull interfaces; do not also package xmlpull.jar.
configurations.configureEach { exclude(group = "xmlpull", module = "xmlpull") }

// Follow Guava's own JreConstraint integration test: settle both legacy and
// current capability conflicts in favor of the JRE variant required by SDK tools.
configurations.configureEach {
    for (capability in listOf("com.google.guava:guava", "com.google.collections:google-collections")) {
        resolutionStrategy.capabilitiesResolution.withCapability(capability) {
            candidates.firstOrNull { it.variantName.contains("jre", ignoreCase = true) }?.let { select(it) }
        }
    }
}

// A source checkout deliberately omits the large engine. Never produce a silently
// broken APK if it was not restored, or if an unexpected executable was supplied.
val verifyPaidRuntime = tasks.register("verifyPaidRuntime") {
    doLast {
        val engine = layout.projectDirectory.file("src/main/jniLibs/arm64-v8a/libopencode.so").asFile
        if (!engine.isFile) throw GradleException("Missing pinned OpenCode runtime. Run: python tools/fetch-paid-engine.py")
        val md = MessageDigest.getInstance("SHA-256")
        engine.inputStream().use { stream ->
            val buffer = ByteArray(1024 * 1024)
            while (true) { val count = stream.read(buffer); if (count < 0) break; md.update(buffer, 0, count) }
        }
        val actual = md.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
        if (actual != "6b6ba0efc603146a9f735d03f0715584a28d3185209deb241bd0827f41a83d36")
            throw GradleException("OpenCode runtime hash mismatch; restore the pinned engine with tools/fetch-paid-engine.py")
    }
}
tasks.configureEach {
    if (name.startsWith("merge") && name.endsWith("NativeLibs") && !name.contains("AndroidTest"))
        dependsOn(verifyPaidRuntime)
}
