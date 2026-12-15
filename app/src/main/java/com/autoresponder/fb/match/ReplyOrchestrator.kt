package com.autoresponder.fb.match

import com.autoresponder.fb.data.AiReplier
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Decides WHO answers a message — a rule or the AI — given the user's chosen order. Pure logic with the
 * AI injected as a lambda, so the real service, the chat simulator and the unit tests all share it.
 *
 * Rules of the game:
 *  - "Rules first": a matching rule answers and the AI is never asked. The AI only fills the gaps.
 *  - "AI first": the AI gets the first try (with a time budget). Only a REAL answer beats a rule; if the
 *    AI fails, is rate-limited, is too slow, or says "ask the admin", the rule answers immediately.
 *  - A conversation-flow rule always wins, and a rule that matches but is held back (paused) keeps the
 *    contact silent: the AI must never bypass a pause.
 *  - The AI is asked at most once per message, whichever stage needs it first.
 */
object ReplyOrchestrator {

    /** In "AI first" mode, how long we wait for the AI before letting the rule answer instead. */
    const val AI_FIRST_TIMEOUT_MILLIS = 10_000L

    sealed class Plan {
        /** The AI's [outcome] is delivered (real answer, fallback text, or a failure to log). */
        data class UseAi(val outcome: AiReplier.Outcome, val overridesRule: Boolean) : Plan()

        /** A rule answers. [aiTried] = what the AI said first, when it was asked and passed (for the trace). */
        data class UseRule(val eval: RuleEvaluation, val aiTried: AiReplier.Outcome?) : Plan()

        /** Nobody answers; log [RuleEvaluation.noMatchReason]. */
        data class NoReply(val eval: RuleEvaluation) : Plan()
    }

    private class Holder(val value: AiReplier.Outcome?)

    /** Marks an answer that came from the data engine (no AI) — see DataAnswerEngine. */
    const val DATA_LABEL = "DATA"

    /**
     * @param data the optional "answer from stock/info data" engine (null = feature off). When [dataFirst] it is
     *  tried before everything else; otherwise it is tried at the moment the AI would be asked, so the rule /
     *  AI order the user chose is untouched and the data engine simply goes ahead of the AI call.
     */
    suspend fun plan(
        eval: RuleEvaluation,
        aiFirst: Boolean,
        hasChainedRule: Boolean,
        firstTimeoutMillis: Long = AI_FIRST_TIMEOUT_MILLIS,
        data: (suspend () -> AiReplier.Outcome.Reply?)? = null,
        dataFirst: Boolean = true,
        ai: suspend () -> AiReplier.Outcome?
    ): Plan {
        var dataComputed = false
        var dataMemo: AiReplier.Outcome.Reply? = null
        suspend fun askData(): AiReplier.Outcome.Reply? {
            if (!dataComputed) {
                dataMemo = data?.invoke()
                dataComputed = true
            }
            return dataMemo
        }

        // Stage 0 (optional): answer straight from data, ahead of rules and AI. A pause or a conversation
        // flow still keeps priority, exactly as for the AI.
        if (data != null && dataFirst && !hasChainedRule && !eval.blockedByPause) {
            val d = askData()
            if (d != null) return Plan.UseAi(d, overridesRule = eval.rule != null)
        }
        val answerer: suspend () -> AiReplier.Outcome? = {
            if (data != null && !dataFirst) askData() ?: ai() else ai()
        }

        var computed = false
        var memo: AiReplier.Outcome? = null
        suspend fun askAi(timeoutMillis: Long?): AiReplier.Outcome? {
            if (!computed) {
                memo = if (timeoutMillis == null) {
                    answerer()
                } else {
                    withTimeoutOrNull(timeoutMillis) { Holder(answerer()) }?.value
                        ?: AiReplier.Outcome.Failed("AI terlalu lama (lebih dari ${timeoutMillis / 1000} detik)")
                }
                computed = true
            }
            return memo
        }

        if (AiReplier.goesFirst(aiFirst, hasChainedRule, eval.blockedByPause)) {
            val first = askAi(firstTimeoutMillis)
            if (AiReplier.isRealAnswer(first)) return Plan.UseAi(first!!, overridesRule = eval.rule != null)
        }
        if (eval.rule != null) return Plan.UseRule(eval, if (computed) memo else null)
        if (!eval.blockedByPause) {
            val outcome = askAi(null)
            if (outcome != null) return Plan.UseAi(outcome, overridesRule = false)
        }
        return Plan.NoReply(eval)
    }
}
