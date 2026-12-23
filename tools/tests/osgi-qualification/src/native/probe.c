#include <jni.h>
extern int probe_dependency_version(void);
JNIEXPORT jint JNICALL Java_probe_impl_Provider_00024Native_value(JNIEnv *env, jclass type) {
    (void)env; (void)type;
    return probe_dependency_version();
}
