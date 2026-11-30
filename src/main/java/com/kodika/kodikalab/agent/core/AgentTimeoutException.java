package com.kodika.kodikalab.agent.core;

/** El mensaje agotó su tiempo total; se responde 504. */
public class AgentTimeoutException extends RuntimeException {
    public AgentTimeoutException(String message) {
        super(message);
    }
}
