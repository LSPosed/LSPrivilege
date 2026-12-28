package org.lsposed.lsprivilege.run;

import org.lsposed.lsprivilege.run.RunExecutionInputParcel;

/** Physical preparation capabilities; the callable graph travels over execution kRPC. */
parcelable RunExecutionPreparation {
    String runId;
    long generation;
    RunExecutionInputParcel descriptor;
    List<RunExecutionInputParcel> inputs;
}
