package com.kodika.kodikalab.agent.app.dto;

/**
 * Un destino de la aplicación (US-21): una clave estable y su nombre en pantalla. La ruta la conoce el frontend; ni el
 * modelo ni el backend envían direcciones.
 */
public record NavigationInfo(String destination, String label) {
}
