#include <jni.h>
#include "diagnose_state.h"

JNIEXPORT jint JNICALL
Java_org_lsposed_lsprivilege_firstparty_diagnose_planprovider_DiagnoseProviderNative_next(
        JNIEnv *env, jobject instance) {
    (void)env;
    (void)instance;
    return diagnose_next_value();
}
