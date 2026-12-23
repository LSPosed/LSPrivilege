# Android platform runtime bundles

This module derives the approved fixed Apache Felix SCR 2.3.0 and ConfigAdmin
1.10.0 releases using the normal bnd/D8 build tools. Their original SHA-256
identities are pinned. Only their known JavaSE EE requirements are replaced
with the Android minimum-SDK requirement; other requirements and resources
are retained, and implementation class bytes remain unchanged before D8.
Plugin authors' explicit EE requirements are unaffected.

From the repository root:

```shell
./gradlew :plugin-devel:android-runtime:assemble
```

The explicit target is Android Platform 37.0, Build Tools 37.0.0, minimum API
31. SDK discovery uses ANDROID_HOME, ANDROID_SDK_ROOT, or root local.properties.

Consumers use the Gradle outgoing configurations `androidScrBundleElements`
and `androidConfigAdminBundleElements`. Both publish the independent
`android-runtime` classifier under their original Maven coordinates.
The module also produces `build/outputs/android-platform/platform-runtime-android.zip`
containing Maven-layout derived artifacts and a Repository XML index of final
DEX content. Each derived JAR contains original coordinate/content and tool
provenance at `META-INF/lsprivilege/platform-derivation.json`.

Compile support dependencies are D8 inputs, not an implicit installed runtime
closure. The Android loader must supply the required OSGi services/packages
and real SDK capability. Building these artifacts does not prove SCR/CA
service startup or configuration behavior on a device.
