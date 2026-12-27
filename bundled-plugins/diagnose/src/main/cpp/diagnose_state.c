#include "diagnose_state.h"
#include <stdatomic.h>

// This state belongs to the dependency library, not its JNI consumer.
static atomic_int calls = 0;

int diagnose_next_value(void) {
    return atomic_fetch_add(&calls, 1) + 1;
}
