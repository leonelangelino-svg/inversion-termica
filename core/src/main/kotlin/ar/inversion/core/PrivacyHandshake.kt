package ar.inversion.core

/**
 * Diálogo del modo privado de la Kestrel (comandos 129 y 130), sin depender de Android.
 * Si la Kestrel quedó vinculada a otro teléfono o app, rechaza el PIN aunque sea correcto:
 * en ese caso se libera la vinculación anterior una sola vez y se vuelve a intentar.
 */
class PrivacyHandshake(private val pin: String, private val hostPin: String) {
    sealed class Action {
        /** [label] es para el diagnóstico: nunca incluye el PIN. */
        data class Send(val packet: ByteArray, val label: String) : Action()
        /** Se pueden pedir las mediciones. */
        data class Ready(val note: String) : Action()
        object NeedPin : Action()
        object Rejected : Action()
    }

    private enum class Step { STATUS, AUTH, RELEASE, AUTH_AGAIN, DONE }
    private var step = Step.STATUS
    private val validPin get() = pin.length == 4 && pin.all { it in '0'..'9' }

    val finished get() = step == Step.DONE

    fun start(): List<Action> {
        step = Step.STATUS
        return listOf(Action.Send(Link.command(Link.CMD_GET_PRIVACY_STATUS), "pregunta modo privado"))
    }

    fun on(p: LinkPacket): List<Action> = when (step) {
        Step.STATUS -> when {
            p is LinkPacket.Data -> {
                val ack = Action.Send(Link.ack(), "confirma")
                val private = p.data.isNotEmpty() && p.data[0].toInt() != 0
                when {
                    !private -> listOf(ack, done("sin modo privado"))
                    !validPin -> { step = Step.DONE; listOf(ack, Action.NeedPin) }
                    else -> { step = Step.AUTH; listOf(ack, auth()) }
                }
            }
            p is LinkPacket.Nack && p.command == Link.CMD_GET_PRIVACY_STATUS -> listOf(done("no maneja modo privado"))
            else -> emptyList()
        }
        Step.AUTH, Step.AUTH_AGAIN -> when {
            p is LinkPacket.Ack && p.command == Link.CMD_AUTH_PRIVACY ->
                listOf(done(if (step == Step.AUTH) "PIN aceptado" else "PIN aceptado después de liberar la vinculación anterior"))
            p is LinkPacket.Nack && p.command == Link.CMD_AUTH_PRIVACY ->
                if (step == Step.AUTH) {
                    step = Step.RELEASE
                    listOf(Action.Send(Link.releasePrivacy(pin), "libera vinculación anterior"))
                } else { step = Step.DONE; listOf(Action.Rejected) }
            else -> emptyList()
        }
        Step.RELEASE -> when {
            p is LinkPacket.Ack && p.command == Link.CMD_AUTH_PRIVACY -> { step = Step.AUTH_AGAIN; listOf(auth()) }
            p is LinkPacket.Nack && p.command == Link.CMD_AUTH_PRIVACY -> { step = Step.DONE; listOf(Action.Rejected) }
            else -> emptyList()
        }
        Step.DONE -> if (p is LinkPacket.Data) listOf(Action.Send(Link.ack(), "confirma")) else emptyList()
    }

    /** La Kestrel no contestó: se intenta leer igual, porque las mediciones no van cifradas. */
    fun timeout(): List<Action> = if (step == Step.DONE) emptyList() else listOf(done("sin respuesta al modo privado"))

    private fun auth() = Action.Send(Link.authPrivacy(pin, hostPin), "envía PIN")
    private fun done(note: String): Action { step = Step.DONE; return Action.Ready(note) }
}
