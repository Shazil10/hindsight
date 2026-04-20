package com.hindsight.config

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe

/**
 * API keys / tokens. Stored via `PasswordSafe` — backed by the OS keychain
 * (macOS Keychain, Windows Credential Manager, Linux libsecret/KWallet).
 * Never written to XML settings. Never logged.
 */
object HindsightSecrets {
    private const val SUBSYSTEM = "Hindsight"

    var openAiApiKey: String?
        get() = read(KEY_OPENAI)
        set(value) = write(KEY_OPENAI, "openai", value)

    var supabaseAnonKey: String?
        get() = read(KEY_SUPABASE_ANON)
        set(value) = write(KEY_SUPABASE_ANON, "supabase", value)

    private fun attr(key: String): CredentialAttributes =
        CredentialAttributes(generateServiceName(SUBSYSTEM, key))

    private fun read(key: String): String? =
        PasswordSafe.instance.getPassword(attr(key))

    private fun write(key: String, user: String, value: String?) {
        val attr = attr(key)
        if (value.isNullOrBlank()) {
            PasswordSafe.instance.set(attr, null)
        } else {
            PasswordSafe.instance.set(attr, Credentials(user, value))
        }
    }

    private const val KEY_OPENAI = "openai_api_key"
    private const val KEY_SUPABASE_ANON = "supabase_anon_key"
}
