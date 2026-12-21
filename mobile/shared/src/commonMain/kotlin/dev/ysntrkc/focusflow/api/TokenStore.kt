package dev.ysntrkc.focusflow.api

/**
 * Where the refresh token lives between launches. On Android it is an AES-GCM key in the
 * Keystore with the ciphertext in DataStore (§3.13). Every method throws when storage fails.
 */
public interface TokenStore {
    public suspend fun read(): String?

    public suspend fun write(refreshToken: String)

    public suspend fun clear()
}
