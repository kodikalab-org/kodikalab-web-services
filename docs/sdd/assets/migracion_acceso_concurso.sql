-- KodikaLab - Migracion de acceso a concursos privados
--
-- Crea competencia_acceso: el usuario que valido la clave de una competencia
-- PRIVADO_PASS. Una concesion por (competencia, usuario).
-- Extension aprobada del ERD (ver oficial.erd).
--
-- Ejecutar solamente sobre una base de datos existente (produccion usa
-- ddl-auto=validate), despues de realizar un respaldo.

BEGIN;

CREATE TABLE IF NOT EXISTS public.competencia_acceso (
    id             SERIAL PRIMARY KEY,
    competencia_id INTEGER NOT NULL,
    usuario_id     INTEGER NOT NULL,
    concedido_en   TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_competencia_acceso UNIQUE (competencia_id, usuario_id),
    CONSTRAINT fk_competencia_acceso_competencia
        FOREIGN KEY (competencia_id) REFERENCES public.competencia (id),
    CONSTRAINT fk_competencia_acceso_usuario
        FOREIGN KEY (usuario_id) REFERENCES public.usuario (id)
);

COMMIT;

-- Verificar la tabla y sus restricciones.
SELECT
    conname AS nombre_restriccion,
    pg_get_constraintdef(oid) AS definicion
FROM pg_constraint
WHERE conrelid = 'public.competencia_acceso'::regclass
ORDER BY conname;
