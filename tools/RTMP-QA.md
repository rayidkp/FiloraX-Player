# Optional RTMP device QA (not included in the default app)

This is a source-only candidate for plain, credential-free RTMP.
Do not publish as supported until real playback passes on 16 KB ARM64 Android.
No RTMPS: the source builds NO_CRYPTO.

1. Install Android NDK r28c (28.2.13676358), CMake, Ninja and JDK 17+. Set
   ANDROID_NDK_HOME to that NDK. Run the normal Next Player bootstrap.
2. Download v3.2.0.m2 at commit f0f713a1c88f72f62f177d035c38cc88a27be8c5:
   https://codeload.github.com/mcxinyu/LibRtmp-Client-for-Android/tar.gz/refs/tags/v3.2.0.m2
   The staging command verifies SHA-256; it does not execute the fork's
   wrappers, Gradle build or JitPack scripts.
3. Run bash tools/stage-rtmp-qa.sh path/to/rtmp-source.tar.gz.
   Builds all four ABIs, requires 16 KB alignment and congruence for each ELF
   LOAD and a 16 KB-aligned GNU_RELRO end, and retains both licenses. It fails
   closed on a failed check. Do not run Gradle clean after staging (app/build).
4. Build the separate preview using -PfiloraxPreview=true -PfiloraxRtmpQa=true.
   Uses official AndroidX Media3 1.11.1 RTMP, excluding the default unaligned
   io.antmedia:rtmp-client and using the local source-built AAR instead.
5. Recheck final APK with zipalign -c -P 16 4 and inspect its native binaries.
   On the fixture Android device confirm adb shell getconf PAGE_SIZE is 16384.
   Play a local/LAN RTMP fixture you own: for example synthetic H.264/AAC on an
   isolated test server at rtmp://fixture-host:1935/live/fixture. Assert
   first decoded frame/audio, not only linkage. Confirm default build denies
   RTMP and QA rejects query/userinfo/RTMPS.
6. If redistributing a resulting QA APK, retain exact corresponding native
   source, the build modifications, both licenses/notices and applicable LGPL
   relinking/replacement rights. Exact source archive is saved next to the
   local AAR, not bundled in the APK.
