package com.autoresponder.fb.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.databinding.ItemRuleBinding

class RuleAdapter(
    private val onClick: (Rule) -> Unit,
    private val onDeleteClick: (Rule) -> Unit,
    private val onDuplicateClick: (Rule) -> Unit,
    private val onToggleEnabled: (Rule) -> Unit
) : ListAdapter<Rule, RuleAdapter.RuleViewHolder>(DIFF_CALLBACK) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RuleViewHolder {
        val binding = ItemRuleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return RuleViewHolder(binding)
    }

    override fun onBindViewHolder(holder: RuleViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class RuleViewHolder(private val binding: ItemRuleBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(rule: Rule) {
            binding.textTrigger.text = rule.triggerVariants.joinToString(" / ")
            binding.textReply.text = rule.replyText
            binding.textMeta.text = "${matchTypeShortLabel(rule.matchType)} · ${if (rule.enabled) "Aktif" else "Nonaktif"}"
            // Switch state is set with the listener detached, then re-attached, so binding a row (or a
            // DiffUtil refresh) never counts as the user flipping it.
            binding.switchEnabled.setOnCheckedChangeListener(null)
            binding.switchEnabled.isChecked = rule.enabled
            binding.switchEnabled.setOnCheckedChangeListener { _, isChecked ->
                if (isChecked != rule.enabled) onToggleEnabled(rule)
            }
            // A switched-off rule is visibly dimmed so it is obvious at a glance which ones are inactive.
            val dim = if (rule.enabled) 1f else 0.45f
            binding.textTrigger.alpha = dim
            binding.textReply.alpha = if (rule.enabled) 0.8f else 0.35f
            binding.textMeta.alpha = dim
            binding.root.setOnClickListener { onClick(rule) }
            binding.buttonDeleteRule.setOnClickListener { onDeleteClick(rule) }
            binding.buttonDuplicateRule.setOnClickListener { onDuplicateClick(rule) }

            // Uses the same Rule.appliesToPlatform() the live matching pipeline itself calls,
            // instead of a separate reimplementation of the comma-split/parse logic — a prior
            // version duplicated that parsing here, which could silently drift out of sync with
            // the canonical semantics (case-sensitivity, alias handling, etc.) on a future edit
            // to only one copy, showing badges that don't reflect which platforms a rule actually
            // fires on.
            binding.badgeFacebook.visibility = if (rule.appliesToPlatform(Platform.FACEBOOK)) View.VISIBLE else View.GONE
            binding.badgeWhatsapp.visibility = if (rule.appliesToPlatform(Platform.WHATSAPP)) View.VISIBLE else View.GONE
            binding.badgeTelegram.visibility = if (rule.appliesToPlatform(Platform.TELEGRAM)) View.VISIBLE else View.GONE
            binding.badgeInstagram.visibility = if (rule.appliesToPlatform(Platform.INSTAGRAM)) View.VISIBLE else View.GONE
        }
    }

    companion object {
        private val DIFF_CALLBACK = object : DiffUtil.ItemCallback<Rule>() {
            override fun areItemsTheSame(oldItem: Rule, newItem: Rule) = oldItem.id == newItem.id
            override fun areContentsTheSame(oldItem: Rule, newItem: Rule) = oldItem == newItem
        }
    }
}

// Short Indonesian label for the rule list (the enum name like "SIMILARITY" meant nothing to
// non-technical users).
private fun matchTypeShortLabel(type: com.autoresponder.fb.data.MatchType): String = when (type) {
    com.autoresponder.fb.data.MatchType.EXACT -> "Sama persis"
    com.autoresponder.fb.data.MatchType.WILDCARD -> "Pola *"
    com.autoresponder.fb.data.MatchType.SIMILARITY -> "Mirip"
    com.autoresponder.fb.data.MatchType.REGEX -> "RegEx"
    com.autoresponder.fb.data.MatchType.WELCOME -> "Sapaan kontak baru"
}
