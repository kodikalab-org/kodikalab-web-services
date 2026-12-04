-- KodikaLab - Migracion de bibliografia adicional de problemas asignados (US-20)
--
-- Crea bibliografia_problema: enlaces de apoyo que el coach responsable asocia
-- a un problema asignado. Un enlace no se repite en la misma asignacion.
-- documento_id apunta, si corresponde, a un recurso de la biblioteca (sin FK).
-- Extension aprobada del ERD (ver oficial.erd). Idempotente.
--
-- Ejecutar solamente sobre una base de datos existente (produccion usa
-- ddl-auto=validate), despues de realizar un respaldo.

BEGIN;

CREATE TABLE IF NOT EXISTS public.bibliografia_problema (
    id                      SERIAL PRIMARY KEY,
    competencia_problema_id INTEGER NOT NULL,
    titulo                  VARCHAR(200) NOT NULL,
    enlace                  VARCHAR(500) NOT NULL,
    documento_id            UUID,
    creado_por              INTEGER NOT NULL,
    creado_en               TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_bibliografia_problema UNIQUE (competencia_problema_id, enlace),
    CONSTRAINT fk_bibliografia_problema_asignacion
        FOREIGN KEY (competencia_problema_id) REFERENCES public.competencia_problema (id),
    CONSTRAINT fk_bibliografia_problema_usuario
        FOREIGN KEY (creado_por) REFERENCES public.usuario (id)
);

COMMIT;

-- Verificar la tabla y sus restricciones.
SELECT
    conname AS nombre_restriccion,
    pg_get_constraintdef(oid) AS definicion
FROM pg_constraint
WHERE conrelid = 'public.bibliografia_problema'::regclass
ORDER BY conname;
