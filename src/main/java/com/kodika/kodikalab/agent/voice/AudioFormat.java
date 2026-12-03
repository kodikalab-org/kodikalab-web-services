package com.kodika.kodikalab.agent.voice;

import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Formatos de audio aceptados para dictado. El tipo declarado por el navegador (por ejemplo
 * {@code audio/webm;codecs=opus}) y los primeros bytes deben coincidir con uno de ellos.
 */
enum AudioFormat {
    WEBM("webm", Set.of("audio/webm", "video/webm")),
    OGG("ogg", Set.of("audio/ogg", "application/ogg", "video/ogg", "audio/opus")),
    MP4("m4a", Set.of("audio/mp4", "audio/x-m4a", "audio/m4a", "audio/aac", "video/mp4")),
    MP3("mp3", Set.of("audio/mpeg", "audio/mp3", "audio/x-mpeg")),
    WAV("wav", Set.of("audio/wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")),
    FLAC("flac", Set.of("audio/flac", "audio/x-flac"));

    private final String extension;
    private final Set<String> mimeTypes;

    AudioFormat(String extension, Set<String> mimeTypes) {
        this.extension = extension;
        this.mimeTypes = mimeTypes;
    }

    String extension() {
        return extension;
    }

    /** Tipo MIME sin parámetros y en minúsculas; vacío si no se declaró. */
    static String baseType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int separator = contentType.indexOf(';');
        return (separator < 0 ? contentType : contentType.substring(0, separator)).trim().toLowerCase(Locale.ROOT);
    }

    static boolean declaresAudio(String contentType, String filename) {
        String type = baseType(contentType);
        for (AudioFormat format : values()) {
            if (format.mimeTypes.contains(type)) {
                return true;
            }
        }
        // Some clients send a generic type: fall back to the extension of the file name.
        boolean generic = type.isEmpty() || type.equals("application/octet-stream");
        return generic && extensionOf(filename).flatMap(AudioFormat::byExtension).isPresent();
    }

    private static Optional<String> extensionOf(String filename) {
        if (filename == null) {
            return Optional.empty();
        }
        int dot = filename.lastIndexOf('.');
        return dot < 0 ? Optional.empty() : Optional.of(filename.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static Optional<AudioFormat> byExtension(String extension) {
        return switch (extension) {
            case "webm" -> Optional.of(WEBM);
            case "ogg", "oga", "opus" -> Optional.of(OGG);
            case "mp4", "m4a" -> Optional.of(MP4);
            case "mp3", "mpeg", "mpga" -> Optional.of(MP3);
            case "wav" -> Optional.of(WAV);
            case "flac" -> Optional.of(FLAC);
            default -> Optional.empty();
        };
    }

    /** Light magic-byte sniff of the container; empty when the bytes are not a supported audio container. */
    static Optional<AudioFormat> sniff(byte[] data) {
        if (data.length >= 4 && (data[0] & 0xFF) == 0x1A && (data[1] & 0xFF) == 0x45 && (data[2] & 0xFF) == 0xDF
                && (data[3] & 0xFF) == 0xA3) {
            return Optional.of(WEBM);
        }
        if (startsWith(data, 0, "OggS")) {
            return Optional.of(OGG);
        }
        if (data.length >= 12 && startsWith(data, 4, "ftyp")) {
            return Optional.of(MP4);
        }
        if (data.length >= 12 && startsWith(data, 0, "RIFF") && startsWith(data, 8, "WAVE")) {
            return Optional.of(WAV);
        }
        if (startsWith(data, 0, "fLaC")) {
            return Optional.of(FLAC);
        }
        if (startsWith(data, 0, "ID3") || (data.length >= 2 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xE0) == 0xE0)) {
            return Optional.of(MP3);
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] data, int offset, String ascii) {
        if (data.length < offset + ascii.length()) {
            return false;
        }
        for (int i = 0; i < ascii.length(); i++) {
            if (data[offset + i] != (byte) ascii.charAt(i)) {
                return false;
            }
        }
        return true;
    }
}
