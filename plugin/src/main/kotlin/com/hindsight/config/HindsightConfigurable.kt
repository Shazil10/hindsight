package com.hindsight.config

import com.intellij.openapi.options.Configurable
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.Insets
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JPasswordField
import javax.swing.JSpinner
import javax.swing.SpinnerNumberModel

/**
 * Settings → Tools → Hindsight.
 *
 * Plain Swing grid (not the UI DSL) for forward/backward compatibility across
 * IntelliJ Platform minor versions — the DSL changes shape every couple of releases.
 */
class HindsightConfigurable : Configurable {
    private val settings get() = HindsightSettings.getInstance()

    private val displayNameField = JBTextField()
    private val supabaseUrlField = JBTextField()
    private val openAiKeyField = JPasswordField()
    private val supabaseKeyField = JPasswordField()
    private val syncEnabledBox = JBCheckBox("Enable cloud sync")
    private val includeDiffsBox = JBCheckBox("Include full diff bodies in sync")
    private val warnSpinner = JSpinner(SpinnerNumberModel(0.70, 0.0, 1.0, 0.05))
    private val semanticSpinner = JSpinner(SpinnerNumberModel(0.72, 0.0, 1.0, 0.05))

    override fun getDisplayName(): String = "Hindsight"

    override fun createComponent(): JComponent {
        val form = JPanel(GridBagLayout()).apply { border = JBUI.Borders.empty(12) }
        val gbc = GridBagConstraints().apply {
            fill = GridBagConstraints.HORIZONTAL
            insets = Insets(4, 4, 4, 4)
            gridx = 0; gridy = 0; weightx = 0.0
        }

        fun addRow(label: String?, component: JComponent, hint: String? = null) {
            if (label != null) {
                gbc.gridx = 0; gbc.weightx = 0.0
                form.add(JBLabel(label), gbc)
                gbc.gridx = 1; gbc.weightx = 1.0
            } else {
                gbc.gridx = 1; gbc.weightx = 1.0
            }
            form.add(component, gbc)
            gbc.gridy++
            if (hint != null) {
                gbc.gridx = 1; gbc.weightx = 1.0
                val c = JBLabel("<html><i>$hint</i></html>")
                c.foreground = JBUI.CurrentTheme.ContextHelp.FOREGROUND
                form.add(c, gbc)
                gbc.gridy++
            }
        }

        addRow("Display name:", displayNameField,
            "Used as <code>synced_by</code> on attempts that reach the team's Supabase.")
        addRow("OpenAI API key:", openAiKeyField,
            "Stored in PasswordSafe (OS keychain). Used for summaries + embeddings.")
        addRow("Supabase URL:", supabaseUrlField,
            "Blank = local-only mode.")
        addRow("Supabase anon key:", supabaseKeyField)
        addRow(null, syncEnabledBox)
        addRow(null, includeDiffsBox, "Off by default; diffs stay local unless you opt in.")
        addRow("Warn threshold (0–1):", warnSpinner)
        addRow("Semantic threshold (0–1):", semanticSpinner)

        val outer = JPanel(BorderLayout()).apply { add(form, BorderLayout.NORTH) }
        reset()
        return outer
    }

    override fun isModified(): Boolean {
        val s = settings.state
        return displayNameField.text != s.displayName ||
            supabaseUrlField.text != s.supabaseUrl ||
            String(openAiKeyField.password) != (HindsightSecrets.openAiApiKey ?: "") ||
            String(supabaseKeyField.password) != (HindsightSecrets.supabaseAnonKey ?: "") ||
            syncEnabledBox.isSelected != s.syncEnabled ||
            includeDiffsBox.isSelected != s.includeDiffBodies ||
            (warnSpinner.value as Number).toDouble() != s.warnThreshold ||
            (semanticSpinner.value as Number).toDouble() != s.semanticThreshold
    }

    override fun apply() {
        val s = settings.state
        s.displayName = displayNameField.text.trim().ifEmpty { System.getProperty("user.name") ?: "you" }
        s.supabaseUrl = supabaseUrlField.text.trim()
        s.syncEnabled = syncEnabledBox.isSelected
        s.includeDiffBodies = includeDiffsBox.isSelected
        s.warnThreshold = (warnSpinner.value as Number).toDouble()
        s.semanticThreshold = (semanticSpinner.value as Number).toDouble()
        HindsightSecrets.openAiApiKey =
            String(openAiKeyField.password).trim().takeIf { it.isNotEmpty() }
        HindsightSecrets.supabaseAnonKey =
            String(supabaseKeyField.password).trim().takeIf { it.isNotEmpty() }
    }

    override fun reset() {
        val s = settings.state
        displayNameField.text = s.displayName
        supabaseUrlField.text = s.supabaseUrl
        openAiKeyField.text = HindsightSecrets.openAiApiKey ?: ""
        supabaseKeyField.text = HindsightSecrets.supabaseAnonKey ?: ""
        syncEnabledBox.isSelected = s.syncEnabled
        includeDiffsBox.isSelected = s.includeDiffBodies
        warnSpinner.value = s.warnThreshold
        semanticSpinner.value = s.semanticThreshold
    }
}
