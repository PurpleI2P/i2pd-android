plugins {
    alias(libs.plugins.android.library)
}

// i2pd version as "git describe --tags" of the submodule, as USE_GIT_VERSION of the i2pd Makefile:
// "3.0.0" on a tagged commit, "3.0.0-59-g6b214f74" between releases. Without git or tags (a shallow
// clone) i2pd falls back to the version in version.h.
val i2pdGitVersion: String = runCatching {
    val describe = providers.exec {
        commandLine("git", "-C", rootDir.resolve("binary/jni/i2pd").absolutePath, "describe", "--tags")
        isIgnoreExitValue = true
    }
    if (describe.result.get().exitValue == 0) describe.standardOutput.asText.get().trim() else ""
}.getOrDefault("") // no git at all

android {
    namespace = "org.purplei2p.i2pd.nativelib"
    compileSdk = libs.versions.compileSdk.get().toInt()
    ndkVersion = libs.versions.ndk.get()

    defaultConfig {
        minSdk = libs.versions.minSdk.get().toInt()
        consumerProguardFiles("consumer-rules.pro")

        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }

        externalNativeBuild {
            ndkBuild {
                // deps.mk and prebuilt dependencies live in binary/jni, see binary/jni/build.sh
                arguments += "I2PD_DEPS_ROOT=${rootDir.absolutePath}/binary/jni"
                arguments += "I2PD_GITVER=$i2pdGitVersion"
                arguments += "-j${Runtime.getRuntime().availableProcessors()}"
            }
        }
    }

    externalNativeBuild {
        ndkBuild {
            path = file("jni/Android.mk")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
