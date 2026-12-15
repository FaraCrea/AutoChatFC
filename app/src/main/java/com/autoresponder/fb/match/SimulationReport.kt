package com.autoresponder.fb.match

import com.autoresponder.fb.data.AiReplier
import com.autoresponder.fb.data.Rule

/** One line of the chat-simulator trace. */
data class TraceStep(val kind: Kind, val title: String, val detail: String = "") {
    enum class Kind { INFO, OK, WARN, FAIL, FINAL }
}

/**
 * Turns "what the real pipeline decided" into a readable step-by-step trace for the chat simulator, so
 * the user can see exactly WHY a message would be answered by a rule, by the AI, or not at all.
 * Pure formatting: all decisions come from [RuleEvaluator] and [ReplyOrchestrator].
 */
object SimulationReport {

    fun build(
        orderLabel: String,
        eval: RuleEvaluation,
        plan: ReplyOrchestrator.Plan,
        aiRaw: AiReplier.Outcome?,
        ruleReplyPreview: (Rule) -> String
    ): List<TraceStep> {
        val steps = mutableListOf<TraceStep>()
        steps += TraceStep(TraceStep.Kind.INFO, "Urutan balasan", orderLabel)

        // 1) Rules
        val rule = eval.rule
        steps += if (rule != null) {
            TraceStep(
                TraceStep.Kind.OK, "Rule cocok",
                "Pemicu: ${eval.matchedTrigger ?: rule.triggerText}\nBalasan rule: ${ruleReplyPreview(rule)}"
            )
        } else {
            TraceStep(
                if (eval.blockedByPause) TraceStep.Kind.WARN else TraceStep.Kind.INFO,
                "Tidak ada rule yang menjawab", eval.noMatchReason
            )
        }

        // 2) AI
        steps += when (aiRaw) {
            null -> TraceStep(
                TraceStep.Kind.INFO, "AI tidak dipanggil",
                when {
                    rule != null && plan is ReplyOrchestrator.Plan.UseRule -> "Rule sudah menjawab, jadi AI tidak dipakai (hemat limit)."
                    eval.blockedByPause -> "Rule yang cocok sedang dijeda, AI tetap diam."
                    else -> "AI tidak dipakai untuk pesan ini."
                }
            )
            is AiReplier.Outcome.NotApplicable -> TraceStep(
                TraceStep.Kind.INFO, "AI tidak dipakai",
                "AI mati, belum ada API key, platform ini tidak dicentang, atau ini chat grup."
            )
            is AiReplier.Outcome.Skipped -> TraceStep(TraceStep.Kind.INFO, "AI dilewati", aiRaw.reason)
            is AiReplier.Outcome.Gated -> TraceStep(TraceStep.Kind.INFO, "AI tidak dipanggil (hemat token)", aiRaw.reason)
            is AiReplier.Outcome.Failed -> TraceStep(
                TraceStep.Kind.FAIL, "AI gagal / kena limit",
                aiRaw.reason + if (rule != null) "\nRule menjawab langsung tanpa menunggu AI." else ""
            )
            is AiReplier.Outcome.Reply ->
                if (aiRaw.keyLabel == AiReplier.TEMPLATE_LABEL) TraceStep(
                    TraceStep.Kind.WARN, "Template cadangan (tanpa AI, 0 token)", "${aiRaw.text}" + "\n(${aiRaw.note})"
                ) else if (aiRaw.keyLabel == ReplyOrchestrator.DATA_LABEL) TraceStep(
                    TraceStep.Kind.OK, "Jawaban dari DATA (tanpa AI)", "${aiRaw.text}\n(${aiRaw.note})"
                ) else TraceStep(
                    if (aiRaw.usedFallback) TraceStep.Kind.WARN else TraceStep.Kind.OK,
                    if (aiRaw.usedFallback) "AI tidak tahu → teks 'cek admin'" else "AI menjawab",
                    "${aiRaw.text}\n(${aiRaw.keyLabel} · ${aiRaw.note})"
                )
        }

        // 3) Final decision
        steps += when (plan) {
            is ReplyOrchestrator.Plan.UseRule -> TraceStep(
                TraceStep.Kind.FINAL, "JAWABAN: dari RULE", ruleReplyPreview(plan.eval.rule!!)
            )
            is ReplyOrchestrator.Plan.UseAi -> when (val o = plan.outcome) {
                is AiReplier.Outcome.Reply -> {
                    val source = when (o.keyLabel) {
                        ReplyOrchestrator.DATA_LABEL -> "DATA (tanpa AI)"
                        AiReplier.TEMPLATE_LABEL -> "TEMPLATE CADANGAN (tanpa AI)"
                        else -> "AI"
                    }
                    TraceStep(
                        TraceStep.Kind.FINAL,
                        if (plan.overridesRule) "JAWABAN: dari $source (menggantikan rule)" else "JAWABAN: dari $source",
                        o.text
                    )
                }
                is AiReplier.Outcome.Failed -> TraceStep(TraceStep.Kind.FAIL, "TIDAK DIBALAS", "AI gagal: ${o.reason}")
                is AiReplier.Outcome.Skipped -> TraceStep(TraceStep.Kind.FINAL, "TIDAK DIBALAS", o.reason)
                is AiReplier.Outcome.Gated -> TraceStep(TraceStep.Kind.FINAL, "TIDAK DIBALAS", o.reason)
                is AiReplier.Outcome.NotApplicable -> TraceStep(TraceStep.Kind.FINAL, "TIDAK DIBALAS", eval.noMatchReason)
            }
            is ReplyOrchestrator.Plan.NoReply -> TraceStep(TraceStep.Kind.FINAL, "TIDAK DIBALAS", plan.eval.noMatchReason)
        }
        return steps
    }
}
