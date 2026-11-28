-- Verification of solutions against Codeforces.
-- Run it on the production database BEFORE deploying: production validates the schema (ddl-auto=validate).
ALTER TABLE resolucion_problema ADD COLUMN IF NOT EXISTS id_envio_externo BIGINT;
ALTER TABLE resolucion_problema ADD COLUMN IF NOT EXISTS veredicto_externo VARCHAR(40);
ALTER TABLE resolucion_problema ADD COLUMN IF NOT EXISTS tests_pasados INTEGER;

CREATE UNIQUE INDEX IF NOT EXISTS uq_resolucion_problema_envio_externo
    ON resolucion_problema (practicante_grupo_id, competencia_problema_id, id_envio_externo);
