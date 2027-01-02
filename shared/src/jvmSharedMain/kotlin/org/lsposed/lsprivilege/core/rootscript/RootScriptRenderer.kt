package org.lsposed.lsprivilege.core.rootscript

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptExecutionPlan
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptFinishKind

/** Produces the sole normalized Payload-then-Finish root script text. */
class RootScriptRenderer {
    /** Independent scripts share only the GLR1 file in the explicit worker directory. */
    fun renderScripts(plan: RootScriptExecutionPlan): Pair<String, String> {
        fun script(phase: Phase): String = buildString {
            appendLine("#!/system/bin/sh")
            appendLine(ROOT_SCRIPT_HANDOFF_MARKER)
            appendLine("gl_${phase.name.lowercase()}() (")
            appendLine("cd \"\$1\" || return 64")
            append(render(plan, "result.glr1", phase))
            appendLine(")")
            appendLine("gl_${phase.name.lowercase()} \"\$@\"")
        }
        return script(Phase.Payload) to script(Phase.Finish)
    }

    private enum class Phase { Combined, Payload, Finish }

    private fun StringBuilder.appendPayloadValidation(plan: RootScriptExecutionPlan) {
        appendLine("  exec 8<result.glr1 || return 65")
        appendLine("  exact() { IFS= read -r LINE <&8 && [ \"\$LINE\" = \"\$1\" ]; }")
        appendLine("  field() {")
        appendLine("    IFS= read -r LINE <&8 || return 65")
        appendLine("    case \"\$LINE\" in \"\$1\"*) VALUE=\${LINE#\"\$1\"};; *) return 65;; esac")
        appendLine("    case \"\$VALUE\" in ''|*[!0-9]*|0[0-9]*) return 65;; esac")
        appendLine("  }")
        appendLine("  exact GLR1 && exact 'run=${plan.runId}' && exact 'generation=${plan.generation}' || return 65")
        appendLine("  PAYLOAD_REQUIRED_OK=1")
        appendLine("  PAYLOAD_BLOCKED=0")
        plan.payload.forEach { item ->
            val prefix = PayloadScriptRenderer.shellQuote("payload.${item.itemId}.")
            appendLine("  field ${prefix}state= || return 65; STATE=\$VALUE")
            appendLine("  field ${prefix}reason= || return 65; REASON=\$VALUE")
            appendLine("  field ${prefix}exit_kind= || return 65; KIND=\$VALUE")
            appendLine("  field ${prefix}exit_value= || return 65; EXIT=\$VALUE")
            appendLine("  case \"\$STATE:\$REASON:\$KIND\" in")
            appendLine("    2:0:0|4:1:0|5:9:0|5:10:0|5:13:0|5:14:0|6:8:0|3:3:0|3:4:0|3:7:0) [ \"\$EXIT\" = 0 ] || return 65;;")
            appendLine("    2:0:1) [ \"\$EXIT\" = 0 ] || return 65;;")
            appendLine("    3:5:1) [ \"\$EXIT\" -ge 1 ] && [ \"\$EXIT\" -le 255 ] || return 65;;")
            appendLine("    3:6:2) [ \"\$EXIT\" -ge 1 ] && [ \"\$EXIT\" -le 127 ] || return 65;;")
            appendLine("    *) return 65;;")
            appendLine("  esac")
            appendLine("  if [ \"\$PAYLOAD_BLOCKED\" = 1 ]; then [ \"\$STATE\" = 4 ] || return 65")
            appendLine("  else")
            appendLine("    [ \"\$STATE\" != 4 ] || return 65")
            if (item.required) appendLine("    if [ \"\$STATE\" != 2 ]; then PAYLOAD_REQUIRED_OK=0; PAYLOAD_BLOCKED=1; fi")
            appendLine("  fi")
            }
        appendLine("  if IFS= read -r LINE <&8 || [ -n \"\$LINE\" ]; then return 65; fi")
        appendLine("  exec 8<&-")
    }

    /**
     * Renders deterministic script text for one pre-created result path.
     *
     * @param plan Fully resolved execution plan; no lookup remains below this boundary.
     * @param resultPath Pre-created result path in the RunHost namespace.
     * @return LF-only script ending with a newline.
     */
    fun renderText(plan: RootScriptExecutionPlan, resultPath: String): String = render(plan, resultPath, Phase.Combined)

    private fun render(plan: RootScriptExecutionPlan, resultPath: String, phase: Phase): String {
        plan.validate()
        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine(ROOT_SCRIPT_HANDOFF_MARKER)
            appendLine("set -u")
            appendLine("RESULT=${PayloadScriptRenderer.shellQuote(resultPath)}")
            if (phase == Phase.Finish) {
                appendPayloadValidation(plan)
                appendLine("exec 9>>\"\$RESULT\" || return 65")
            } else appendLine("exec 9>\"\$RESULT\"" + if (phase == Phase.Combined) "" else " || return 65")
            appendLine("write_item() {")
            appendLine("  printf '%s.%s.state=%s\\n' \"\$1\" \"\$2\" \"\$3\" >&9")
            appendLine("  printf '%s.%s.reason=%s\\n' \"\$1\" \"\$2\" \"\$4\" >&9")
            appendLine("  printf '%s.%s.exit_kind=%s\\n' \"\$1\" \"\$2\" \"\$5\" >&9")
            appendLine("  printf '%s.%s.exit_value=%s\\n' \"\$1\" \"\$2\" \"\$6\" >&9")
            appendLine("}")
            if (phase != Phase.Finish) appendLine(
                "printf 'GLR1\\nrun=%s\\ngeneration=%s\\n' " +
                    PayloadScriptRenderer.shellQuote(plan.runId) + " " + plan.generation + " >&9",
            )
            if (phase != Phase.Finish) appendLine("PAYLOAD_REQUIRED_OK=1")
            if (phase != Phase.Finish) appendLine("PAYLOAD_BLOCKED=0")
            if (phase != Phase.Finish) plan.payload.forEach { item ->
                appendLine("# Payload ${item.itemId}")
                appendLine("if [ \"\$PAYLOAD_BLOCKED\" -ne 0 ]; then")
                appendLine(
                    "  write_item payload ${PayloadScriptRenderer.shellQuote(item.itemId)} 4 1 0 0",
                )
                appendLine("else")
                appendLine("  ITEM_EXIT=0")
                val action = PayloadScriptRenderer.render(item)
                action.lines.forEach { line -> appendLine("  $line") }
                appendLine("  if [ \"\$ITEM_EXIT\" -ne 0 ]; then")
                appendLine(
                    "    write_item payload ${PayloadScriptRenderer.shellQuote(item.itemId)} 3 5 1 \"\$ITEM_EXIT\"",
                )
                if (item.required) {
                    appendLine("    PAYLOAD_REQUIRED_OK=0")
                    appendLine("    PAYLOAD_BLOCKED=1")
                }
                appendLine("  elif ${action.acceptanceCondition}; then")
                appendLine(
                    "    write_item payload ${PayloadScriptRenderer.shellQuote(item.itemId)} 2 0 1 0",
                )
                appendLine("  else")
                appendLine(
                    "    write_item payload ${PayloadScriptRenderer.shellQuote(item.itemId)} 5 14 0 0",
                )
                if (item.required) {
                    appendLine("    PAYLOAD_REQUIRED_OK=0")
                    appendLine("    PAYLOAD_BLOCKED=1")
                }
                appendLine("  fi")
                appendLine("fi")
            }
            if (phase != Phase.Payload) plan.finish.forEach { item ->
                appendLine("# Finish ${item.itemId}")
                appendLine(
                    "if [ \"\$PAYLOAD_REQUIRED_OK\" -ne 1 ] && " +
                        "[ ${if (item.alwaysRun) 1 else 0} -ne 1 ]; then",
                )
                appendLine(
                    "  write_item finish ${PayloadScriptRenderer.shellQuote(item.itemId)} 4 1 0 0",
                )
                appendLine("else")
                when (item.kind) {
                    RootScriptFinishKind.COMMAND -> appendFinishProcess(item.itemId, item.args)
                    RootScriptFinishKind.SCRIPT -> appendFinishProcess(
                        item.itemId,
                        listOf("/system/bin/sh", requireNotNull(item.stagedPath)) + item.args,
                    )
                    RootScriptFinishKind.REBOOT -> {
                        appendLine(
                            "  write_item finish ${PayloadScriptRenderer.shellQuote(item.itemId)} 1 0 0 0",
                        )
                        appendLine("  printf 'handoff=1\\ncomplete=1\\n' >&9")
                        appendLine("  sync -f /proc/self/fd/9 2>/dev/null || sync")
                        appendLine("  /system/bin/setprop ctl.restart zygote")
                        appendLine("  exit 0")
                    }
                }
                appendLine("fi")
            }
            if (phase != Phase.Payload) {
                appendLine("printf 'handoff=0\\ncomplete=1\\n' >&9")
                appendLine("sync -f /proc/self/fd/9 2>/dev/null || sync")
            }
            if (phase == Phase.Combined) appendLine("exit 0") else appendLine("exec 9>&-")
        }
    }

    /** Appends one direct process action and its strict exit fact. */
    private fun StringBuilder.appendFinishProcess(itemId: String, argv: List<String>) {
        require(argv.isNotEmpty() && argv.size <= 32) { "invalid Finish argv" }
        appendLine("  ${argv.joinToString(separator = " ") { PayloadScriptRenderer.shellQuote(it) }}")
        appendLine("  ITEM_EXIT=\$?")
        appendLine("  if [ \"\$ITEM_EXIT\" -eq 0 ]; then")
        appendLine("    write_item finish ${PayloadScriptRenderer.shellQuote(itemId)} 2 0 1 0")
        appendLine("  else")
        appendLine(
            "    write_item finish ${PayloadScriptRenderer.shellQuote(itemId)} 3 5 1 \"\$ITEM_EXIT\"",
        )
        appendLine("  fi")
    }

}
