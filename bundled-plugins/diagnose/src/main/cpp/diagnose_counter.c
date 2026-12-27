#include <jni.h>
#include "diagnose_state.h"

JNIEXPORT jint JNICALL
Java_org_lsposed_lsprivilege_firstparty_diagnose_DiagnoseNativeVersion_next(
        JNIEnv *environment, jobject receiver) {
    (void) environment;
    (void) receiver;
    return diagnose_next_value();
}
