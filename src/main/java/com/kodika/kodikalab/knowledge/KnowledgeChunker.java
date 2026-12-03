package com.kodika.kodikalab.knowledge;

import java.util.ArrayList;
import java.util.List;

/**
 * Parte el texto de una página en fragmentos de unos 900 caracteres con 150 de solape, cortando en espacios, para que
 * una idea que cae en el límite quede completa en alguno de ellos. Descarta lo demasiado corto para tener sentido.
 */
final class KnowledgeChunker {
    static final int CHUNK_SIZE = 900;
    static final int CHUNK_OVERLAP = 150;
    private static final int MIN_CHUNK = 40;
    private static final int MIN_BREAK = 200;

    private KnowledgeChunker() {
    }

    record Piece(Integer page, String content) {
    }

    static List<Piece> split(String text, Integer page) {
        List<Piece> pieces = new ArrayList<>();
        if (text == null) {
            return pieces;
        }
        String normalized = text.replaceAll("\\s+", " ").strip();
        int start = 0;
        while (start < normalized.length()) {
            int end = Math.min(normalized.length(), start + CHUNK_SIZE);
            if (end < normalized.length()) {
                int space = normalized.lastIndexOf(' ', end);
                if (space > start + MIN_BREAK) {
                    end = space;
                }
            }
            String piece = normalized.substring(start, end).strip();
            if (piece.length() >= MIN_CHUNK) {
                pieces.add(new Piece(page, piece));
            }
            if (end >= normalized.length()) {
                break;
            }
            start = Math.max(end - CHUNK_OVERLAP, start + 1);
        }
        return pieces;
    }

    /** Texto sin saltos ni espacios repetidos y recortado, para mostrarlo como vista previa. */
    static String snippet(String content, int max) {
        String clean = content == null ? "" : content.replaceAll("\\s+", " ").strip();
        return clean.length() <= max ? clean : clean.substring(0, max - 3).stripTrailing() + "...";
    }
}
