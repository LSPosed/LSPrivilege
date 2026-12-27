#include <jni.h>
#include <stdatomic.h>

// Library-local state distinguishes two captured copies of the same SONAME.
static atomic_int calls = 0;

JNIEXPORT jint JNICALL
Java_org_lsposed_lsprivilege_firstparty_diagnose_DiagnoseNativeVersion_next(
        JNIEnv *environment, jobject receiver) {
    (void) environment;
    (void) receiver;
    return atomic_fetch_add(&calls, 1) + 1;
}
