package com.kodika.kodikalab.agent.core;

import java.time.Duration;
import java.util.function.LongSupplier;

/**
 * Tiempo total de un mensaje, menor que el del frontend. Todo el trabajo del agente corre en el hilo de la petición,
 * así que el plazo vive en ese hilo y cada llamada al modelo lo consulta antes de empezar ({@link ModelCallLog}): al
 * vencer no se hace ninguna llamada más al proveedor ni se ejecuta otra ronda de tools.
 */
public final class AgentDeadline {
    public static final String MESSAGE = "El asistente tardó demasiado en responder. Intenta con una pregunta más "
            + "concreta.";
    private static final ThreadLocal<AgentDeadline> CURRENT = new ThreadLocal<>();

    private final LongSupplier nanoClock;
    private final long endsAt;

    private AgentDeadline(LongSupplier nanoClock, Duration budget) {
        this.nanoClock = nanoClock;
        this.endsAt = nanoClock.getAsLong() + budget.toNanos();
    }

    /** Starts the deadline of the message being served by this thread. */
    public static void start(Duration budget) {
        start(budget, System::nanoTime);
    }

    static void start(Duration budget, LongSupplier nanoClock) {
        CURRENT.set(new AgentDeadline(nanoClock, budget));
    }

    public static void clear() {
        CURRENT.remove();
    }

    /** @throws AgentTimeoutException when this thread's deadline has passed; does nothing when none is running */
    public static void check() {
        AgentDeadline deadline = CURRENT.get();
        if (deadline != null && deadline.nanoClock.getAsLong() - deadline.endsAt >= 0) {
            throw new AgentTimeoutException(MESSAGE);
        }
    }
}
