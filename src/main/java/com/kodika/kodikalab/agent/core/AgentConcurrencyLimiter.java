package com.kodika.kodikalab.agent.core;

import com.kodika.kodikalab.common.exception.ServiceUnavailableException;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Tope global de mensajes atendiéndose a la vez, además del límite por persona: protege la cuota del proveedor y los
 * hilos del servidor cuando varias personas escriben al mismo tiempo. No espera: si está lleno, rechaza.
 */
@Component
public class AgentConcurrencyLimiter {
    public static final String BUSY = "El asistente está atendiendo muchas consultas. Intenta de nuevo en unos "
            + "segundos";

    private final Semaphore permits;

    public AgentConcurrencyLimiter(@Value("${kodikalab.agent.max-concurrent:8}") int maxConcurrent) {
        this.permits = new Semaphore(Math.max(1, maxConcurrent));
    }

    /** @return the handle to close when the message is done */
    public Permit acquire() {
        if (!permits.tryAcquire()) {
            throw new ServiceUnavailableException(BUSY);
        }
        return permits::release;
    }

    @FunctionalInterface
    public interface Permit extends AutoCloseable {
        @Override
        void close();
    }
}
