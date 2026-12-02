package fr.crntech.babyphone.shared

import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.AES
import dev.whyoleg.cryptography.operations.IvAuthenticatedCipher
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.cbor.Cbor

/**
 * CBOR + AES-256-GCM. Frame layout: `nonce(12) || ciphertext+tag`, the nonce being random per frame.
 * Suspending because browsers only expose asynchronous crypto (Web Crypto).
 */
@OptIn(ExperimentalSerializationApi::class)
class PeerCodec private constructor(private val cipher: IvAuthenticatedCipher) {

    suspend fun encode(envelope: Envelope): ByteArray = cipher.encrypt(serialize(envelope))

    /** Returns null for frames that are malformed or not sealed with this pairing's key. */
    suspend fun decode(frame: ByteArray): Envelope? = runCatching { deserialize(cipher.decrypt(frame)) }.getOrNull()

    companion object {
        /** Tolerates fields added by newer app versions. */
        private val CBOR = Cbor { ignoreUnknownKeys = true }

        internal fun serialize(envelope: Envelope) = CBOR.encodeToByteArray(Envelope.serializer(), envelope)

        private fun deserialize(bytes: ByteArray) = CBOR.decodeFromByteArray(Envelope.serializer(), bytes)

        suspend fun create(secret: PairingSecret): PeerCodec {
            val key = CryptographyProvider.Default.get(AES.GCM)
                .keyDecoder()
                .decodeFromByteArray(AES.Key.Format.RAW, secret.encryptionKey())
            return PeerCodec(key.cipher())
        }
    }
}
