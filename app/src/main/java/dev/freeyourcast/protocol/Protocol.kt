package dev.freeyourcast.protocol

/**
 * Contrato comum a todos os protocolos de recepção.
 *
 * Implementações concretas hoje são stubs que registram "não implementado".
 * A arquitetura (iniciar/parar por comando do serviço, expor estado) já está
 * fixa: cada protocolo implementa esta interface e é carregado pelo
 * [dev.freeyourcast.receiver.ReceiverService].
 *
 * TODO(docs/CONTRATO.md): cada protocolo tem um escopo próprio no contrato
 * (portas, descoberta, fluxo de sessão). O stub implementa a casca; o contrato
 * define o comportamento.
 */
interface Protocol {

    /** Identificador estável do protocolo (usado em logs e chaves de config). */
    val id: String

    val isRunning: Boolean

    /** Sobe o protocolo (sockets, anúncio mDNS, listener SSDP). */
    fun start()

    /** Derruba o protocolo e libera portas. */
    fun stop()
}
