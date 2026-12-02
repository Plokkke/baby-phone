package fr.crntech.babyphone.shared

/**
 * A link carrying a [PairingSecret]: `https://host<path>#s=<secret>`.
 * The secret lives in the fragment, which browsers never send to the server.
 * The query form `?s=` is only accepted for Android intent URIs, handed to the app on-device.
 */
open class SecretLink(val path: String) {
    fun build(publicUrl: String, secret: PairingSecret) =
        "${publicUrl.trimEnd('/')}$path#$SECRET_PARAM=${secret.encode()}"

    fun parse(link: String): PairingSecret? {
        val location = link.substringBefore('#')
        if (!location.substringBefore('?').trimEnd('/').endsWith(path)) return null
        return listOf(link.substringAfter('#', ""), location.substringAfter('?', ""))
            .flatMap { it.split('&') }
            .map { it.split('=', limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == SECRET_PARAM }
            ?.let { PairingSecret.decode(it[1]) }
    }

    private companion object {
        const val SECRET_PARAM = "s"
    }
}

/** Pairing QR payload: joins the monitoring room of a family. */
object PairingLink : SecretLink("/pair")

/** Opens the call room whose secret it carries. Never shown in the app: Home Assistant hands it out. */
object CallLink : SecretLink("/call")
