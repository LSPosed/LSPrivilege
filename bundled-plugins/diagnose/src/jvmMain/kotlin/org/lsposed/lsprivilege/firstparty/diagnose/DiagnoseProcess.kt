package org.lsposed.lsprivilege.firstparty.diagnose

internal fun diagnoseProcessId(): Int = ProcessHandle.current().pid().toInt()
