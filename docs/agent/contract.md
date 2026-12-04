# Contrato del agente de KodikaLab (F1.2)

Este documento fija lo que backend y frontend construyen. Hoy funciona **`POST /agent/chat`** con los agentes
`insights` (temas débiles, recomendación y resumen de desempeño del grupo para coaches), `practice` (práctica del practicante), `teams` (US-15),
`actions` (US-19), `navigation`, `general`, `info` (preguntas frecuentes, RAG) y `resources` (biblioteca de recursos, RAG);
el estado de cada pieza está en la sección 7. Los recursos académicos tienen su propia API, `/api/knowledge` (§3.2).

## 1. Reglas generales

- Base: `/api/agent`. Todos los endpoints requieren `Authorization: Bearer <JWT>`.
- La identidad y el rol salen del token. Ningún cuerpo ni parámetro acepta el id del usuario.
- Cada usuario accede solo a sus conversaciones. Una conversación ajena responde `404`.
- Idioma: el asistente responde en español latinoamericano, salvo que el mensaje de la persona esté escrito en otro idioma. `Accept-Language` no lo cambia.
- Errores: el mismo cuerpo que el resto de la API, `{"message": "...", "errors": {}}`.

## 2. Endpoints

| Método y ruta | Para qué | Responsable |
|---|---|---|
| `POST /agent/chat` | Enviar un mensaje de texto | Matías (F2.1) |
| `POST /agent/transcribe` | Transcribir un audio a texto; el texto se envía después por `/agent/chat` (ver §4) | Voz |
| `GET /agent/conversations?page=0&size=20` | Listar mis conversaciones, la más reciente primero (ver §3.1) | Historial |
| `GET /agent/conversations/{id}` | Ver los mensajes de una conversación | Historial |
| `PATCH /agent/conversations/{id}` | Cambiar el título `{ "title": "…" }` | Historial |
| `DELETE /agent/conversations/{id}` | Borrar una conversación y sus mensajes (`204`) | Historial |
| `POST /agent/confirm` | Ejecutar la acción pendiente | Luciano (F4.1) |
| `POST /agent/reject` | Descartar la acción pendiente | Luciano (F4.1) |
| `GET /knowledge/resources`, `GET /knowledge/resources/for-problem/{competitionProblemId}`, `/knowledge/documents` | Recursos académicos y su gestión por el coach; base `/api/knowledge`, no `/api/agent` (ver §3.2) | RAG |

## 3. `POST /agent/chat`

```json
{
  "message": "¿En qué temas está más débil mi equipo?",
  "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44",
  "teamId": 7
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `message` | Sí | De 1 a 1000 caracteres, sin contar espacios en los extremos |
| `conversationId` | No | Si se omite, se crea una conversación (título: el inicio del primer mensaje) y su id vuelve en la respuesta. Si se envía, debe ser una conversación propia: si no existe o es de otra persona, `404` sin llamar al modelo |
| `teamId` | No | Equipo abierto en la aplicación; entero positivo |

**Qué equipo se usa:**

1. Si el usuario nombra un equipo, se busca entre **sus** equipos (sin distinguir mayúsculas ni tildes). Gana sobre
   `teamId`.
2. Si no nombra ninguno, se usa `teamId`.
3. Si no hay `teamId`, el nombre no coincide o coincide con varios, el agente pregunta. Nunca elige otro equipo.

`teamId` no da permisos: el service comprueba que el usuario pueda consultar ese equipo.

### Respuesta `200`

Un solo objeto. `conversationId`, `agent` y `message` están siempre. Los demás bloques **solo aparecen cuando hay
datos**.

```json
{
  "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44",
  "agent": "insights",
  "message": "El tema con menor cobertura es Programación dinámica.",
  "chart": {
    "title": "Cobertura por tema",
    "unit": "%",
    "labels": ["Programación dinámica", "Grafos"],
    "values": [25.00, 60.00]
  }
}
```

| Campo | Tipo | Contenido |
|---|---|---|
| `choices` | objeto | `prompt` y `options` (máximo 10) con `label`, `detail` (texto o `null`) y `message`. Solo cuando el agente `actions` necesita que la persona elija (ver «Selecciones») o cuando `insights` no sabe a qué integrante se refiere el coach (ver «Problemas para un integrante») |
| `agent` | texto | `teams`, `insights`, `practice`, `navigation`, `actions`, `info` o `general` (conversación) |
| `teams` | lista | `groupId`, `name`, `expectedLevel`, `sessionSchedule`, `maxCapacity`, `activeMembers` y `full` (mismo cálculo que `GET /teams`; la búsqueda solo ofrece grupos con cupo), `differences` (vacía = coincidencia exacta) |
| `problems` | lista | `problemId`, `title`, `url`, `topic`, `difficulty`, `reason`, `source` (`CATALOG` o `CODEFORCES`) y `stage` (`WARMUP`, `LEVEL` o `CHALLENGE`; **se omite** fuera de un plan de concurso) |
| `chart` | objeto | `title`, `unit`, `labels`, `values` (un valor por etiqueta) |
| `action` | objeto | `actionId`, `type`, `summary`, `expiresAt` (ISO 8601 con zona), `status` |
| `navigation` | objeto | `destination` (clave) y `label`: el frontend debe ir a ese destino |
| `navigationOptions` | lista | Mismos campos que `navigation`: opciones cuando no queda claro adónde ir |

El `message` de `general` puede usar un Markdown mínimo: párrafos, listas, `**negrita**`, código en línea y bloques de
código. No envía HTML, pero el frontend igual debe tratarlo como texto no confiable.

El frontend **no calcula cifras**: dibuja lo que recibe.

### Selecciones (`choices`, agente `actions`)

```json
{
  "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44",
  "agent": "actions",
  "message": "Hay varios grupos con ese nombre. Elige a cuál quieres unirte.",
  "choices": {
    "prompt": "Elige un grupo",
    "options": [
      { "label": "GPC UPC SENIOR (1)",
        "detail": "Nivel: Avanzado · Horario: Lunes 18:00 · Ingreso directo · 3/10 miembros",
        "message": "Quiero unirme al grupo «GPC UPC SENIOR (1)»" }
    ]
  }
}
```

| Selección | Cuándo | Opciones y `detail` |
|---|---|---|
| Grupo | Sin nombre, sin coincidencia (todos los elegibles) o varias coincidencias (solo esas) | Nivel, horario, «Ingreso directo» o «Requiere aprobación», miembros «n/max» |
| Borrador o publicación | Al crear un grupo sin indicar el modo | «Borrador», «Publicar» |
| Equipo del resultado | Equipo ausente o no único (coach) | Nivel, horario, estado, miembros |
| Competencia | Competencia ausente o no única | Estado y fecha de inicio (`dd/MM/yyyy HH:mm`, hora de Lima) |
| Pendiente o confirmado | Modo del resultado sin indicar; si la competencia no ha finalizado, solo «Pendiente» | Efecto de cada modo |

- Al pulsar una opción, la interfaz envía su `message` tal cual como `message` de `POST /agent/chat`, con el mismo
  `conversationId`. Java reconoce el texto exacto (se ignoran los espacios de los extremos) y aplica la elección sin
  consultar al modelo; el resultado es la siguiente selección, un dato que falta o la propuesta en `action`.
- Las opciones valen para el borrador vigente de esa persona y conversación (cinco minutos). Vencido o sustituido, el
  texto se procesa como un mensaje normal.
- Los nombres repetidos se numeran («(1)», «(2)»). Si hay más de 10, `message` indica escribir el nombre exacto.
- Elegir nunca escribe: la propuesta se ejecuta solo con `POST /agent/confirm`.
- Con la propuesta lista, `message` es «Revisa la propuesta y pulsa Confirmar o Cancelar.». `action.summary`, y los
  mensajes de confirmación y cancelación, son texto en español para la persona. `action.type`, `action.status` y
  `action.expiresAt` son datos: la interfaz los traduce y formatea.
- `choices` se guarda con la respuesta en el historial.

### Errores

| Código | Cuándo |
|---|---|
| `400` | Cuerpo inválido o campo fuera de regla (detalle en `errors`) |
| `401` | Sin token o token inválido |
| `403` | La cuenta no está activa (el mensaje del `403` se muestra tal cual) |
| `404` | La conversación no existe o es de otro usuario |
| `429` | Se superó el límite de mensajes por persona («Alcanzaste el límite de mensajes. Espera un minuto») **o** el proveedor de IA agotó su cupo aun tras los reintentos («El proveedor de IA recibió demasiadas consultas. Espera unos segundos e inténtalo de nuevo») |
| `503` | El proveedor de IA no responde o está desactivado («El asistente de IA no está disponible. Intenta más tarde»), o el asistente está saturado («El asistente está atendiendo muchas consultas. Intenta de nuevo en unos segundos») |
| `504` | El mensaje superó el tiempo total (75 s, configurable): «El asistente tardó demasiado en responder. Intenta con una pregunta más concreta.» No se hacen más llamadas al proveedor |

Todos los errores usan el cuerpo `{ "message": "…", "errors": {} }`.

**Enrutamiento por rol:** el router solo recibe los agentes permitidos para el rol del usuario; además, el código y
cada tool vuelven a comprobar el rol. Una consulta propia de otro rol **no** es un error HTTP. Cuando ningún agente
corresponde o el elegido no tiene tools, responde el agente `general` con `200`: conversa, sabe el rol de la persona y
avisa si la función no está disponible. `general` no tiene tools: no consulta datos de la plataforma ni ejecuta
acciones.

**Contexto del usuario:** el backend agrega al prompt de `insights` y `practice` un resumen corto del usuario
autenticado. Practicante: nivel, rating, objetivo y temas por reforzar, cuando existen. Coach: nivel esperado e
integrantes activos del equipo abierto. Nunca incluye nombres, correos, códigos ni usuarios de Codeforces. Si no se
puede armar, el chat sigue sin él.

**Medición:** por cada llamada al modelo se registra el paso (`router`, `agent`, `conversation` o `navigation`), el
agente, los tokens de entrada y salida si el proveedor los informa, el tiempo y si falló. Nunca el texto.

**Historial:** cada intercambio (mensaje y respuesta completa) se guarda por persona en `conversacion_agente` y
`mensaje_agente`; la respuesta estructurada completa queda en `payload` para volver a dibujar tarjetas, gráficos y
navegación. Se guarda solo cuando el mensaje se respondió con éxito. Al modelo (router, agentes y navegación) se envían
los últimos 10 turnos de la conversación, con un tope de 6000 caracteres (se descartan primero los más antiguos). Las
conversaciones que solo existían en el navegador no se migran. Si el agente pregunta de qué equipo se trata, hay que
repetir la solicitud completa con su nombre.

**Tiempo y concurrencia:** cada mensaje tiene un tiempo total (`kodikalab.agent.deadline`, 75 s) que cubre router,
rondas de tools y reintentos; se comprueba antes de cada llamada al modelo. Además de los 10 mensajes por persona y
minuto hay un tope global de mensajes simultáneos (`kodikalab.agent.max-concurrent`, 8): al llenarse responde `503`.
El agente `info` responde «¿Cómo uso KodikaLab?» con una guía estática de la plataforma por rol
(`prompts/platform.md`).

Los criterios de búsqueda de grupos (`teams`, US-15) y las propuestas de acciones (`actions`, US-19) se guardan en memoria por
persona **y** conversación: otra persona u otra conversación no las ve ni puede confirmarlas. Continuar una conversación
por su `conversationId` conserva el borrador; los turnos guardados viajan también al agente `actions`.

### 3.1 Historial: formas JSON

`GET /agent/conversations` (`page` desde 0; `size` de 1 a 50):

```json
{ "content": [ { "id": "7f2c…", "title": "¿Qué es una cola…", "createdAt": "2026-11-29T19:00:00-05:00",
                 "updatedAt": "2026-11-29T19:05:00-05:00" } ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 }
```

`GET /agent/conversations/{id}`:

```json
{ "id": "7f2c…", "title": "…", "createdAt": "…", "updatedAt": "…",
  "messages": [
    { "id": 1, "role": "USER", "content": "Hola", "createdAt": "…" },
    { "id": 2, "role": "ASSISTANT", "content": "Hola…", "createdAt": "…",
      "response": { "conversationId": "7f2c…", "agent": "general", "message": "Hola…" } } ] }
```

`response` (solo en `ASSISTANT`) es la misma respuesta de `POST /agent/chat`. `PATCH` recibe `{ "title": "…" }` (1 a 120
caracteres, `400` si está vacío) y devuelve el resumen (`id`, `title`, `createdAt`, `updatedAt`). Un `id` ajeno,
inexistente o que no es UUID responde `404` `{ "message": "La conversación no existe" }`.

### Recomendación de problemas para un coach (US-16)

- **Temas:** los de menor cobertura (hasta 5), o el tema que pida el coach (ver «Tema no trabajado»).
- **Dificultad:** el rango pedido; si no, desde la mediana de lo que el equipo resolvió hasta 300 puntos más; sin
  historial con dificultad, de menor a mayor.
- **Fuente:** primero el catálogo, sin problemas ya asignados al equipo. Si no alcanza para 3 por tema, Codeforces. Un
  problema de Codeforces llega sin `problemId`: hay que importarlo (`POST /problems/codeforces/import`) antes de
  asignarlo.
- **Resueltos por el equipo:** se consulta en Codeforces el historial (hasta 5000 envíos) de cada integrante activo. Un
  problema que ya resolvió la mitad o más de los integrantes revisados se descarta; si lo resolvieron menos, su motivo
  dice cuántos, sin nombres ni usuarios. Los historiales se guardan 1 hora en memoria (se pierde al reiniciar). Pasados
  20 segundos no se empiezan consultas nuevas y, tras 2 fallos seguidos de Codeforces, se deja de consultar. Si no se
  revisó a todos, un aviso lo dice; la siguiente petición continúa con los pendientes.
- **Variedad:** el rango se parte en tramos y se toma un problema al azar de cada uno, así los candidatos y las
  propuestas por defecto no son siempre los más fáciles. Sin dificultad máxima, se reparte entre los más fáciles (hasta
  el triple de lo necesario).
- **Selección:** Java arma hasta unos 15 candidatos (repartidos entre los temas, al menos 3 por tema). `recommendProblems`
  los entrega al modelo con una clave (`C1`, `C2`…), tema, dificultad, título y fuente, sin enlaces; el modelo elige con
  `selectProblems` (claves y una razón breve). Java rechaza las claves que no son candidatas. Las tarjetas y sus datos
  salen de Java; la razón del modelo (máximo 200 caracteres) se agrega después de la de Java. Si el modelo no elige o
  ninguna clave es válida, se muestran las propuestas por defecto (hasta 3 por tema).
- **Temas en Codeforces:** sus etiquetas están en inglés; una tabla en el backend relaciona los nombres en español
  (por ejemplo, «Grafos» → `graphs`, «Programación dinámica» → `dp`) ignorando mayúsculas y tildes. Un nombre fuera de
  la tabla solo coincide si es igual a la etiqueta.
- **Asignación:** el chat no asigna. El coach marca las tarjetas y usa «Asignar seleccionados» en la aplicación.
- Sin opciones o sin acceso, no se propone nada y el mensaje explica la condición.
- **Equipo sin historial:** si el reporte de temas no puede armarse porque faltan integrantes activos, asignaciones en
  competencias finalizadas o resoluciones definitivas, las propuestas salen de Codeforces (con o sin tema) y un aviso
  dice que no se basan en resultados de la plataforma; no se señalan temas débiles y la respuesta no trae `chart`. La
  dificultad es el rango pedido; si no, desde la mediana del rating guardado de los integrantes activos hasta 300 puntos
  más; sin ratings, igual a partir del nivel esperado del grupo (principiante 900, intermedio 1200, avanzado 1600); sin
  ninguno, de menor a mayor. La propiedad del grupo se comprueba antes de leer nada. Otros errores de datos del reporte
  se siguen informando como antes.
- **Tema no trabajado:** un tema sin actividad del equipo (con sus sinónimos en Codeforces) se busca en Codeforces, con
  un aviso que además lista los temas disponibles.
- En ambos casos se excluyen lo ya asignado y lo que resolvió la mitad o más de los integrantes revisados. Un problema
  que ya está en el catálogo llega con `problemId` y `source: "CATALOG"`; el resto, como `CODEFORCES`.

### Problemas para un integrante (agente `insights`)

La tool `recommendForMember` recibe solo lo conversado: `memberName`, `teamName`, `topic`, `minDifficulty` y
`maxDifficulty`. Quién pregunta sale de la sesión.

- **A quién:** solo integrantes `ACTIVO` de grupos del propio coach. Vale el nombre completo o palabras completas de él.
  Si no hay coincidencia, la respuesta es la misma exista o no esa persona: «No encontré un integrante activo con ese
  nombre en tus grupos».
- **Ambigüedad:** primero decide el grupo abierto o nombrado; si aún hay varias personas, la respuesta trae `choices`
  (`prompt` «Elige un integrante», máximo 10; `label` es el nombre, numerado «(1)», «(2)» entre homónimos; `detail` son
  sus grupos). Cada `message` repite la petición con el tema y la dificultad y pasa por el router como un mensaje normal.
- **Dificultad:** el rango pedido; si no, alrededor de su rating guardado, la mediana de al menos 5 resueltos en
  Codeforces o su nivel declarado, ajustado a su objetivo como en la práctica del practicante. Un aviso dice cuál se usó.
- **Fuente:** Codeforces, sin lo que ya resolvió ni lo asignado al grupo. Sin usuario de Codeforces o sin respuesta se
  avisa que no se pudo excluir lo resuelto; sin el problemset no se propone nada. El historial comparte la caché de una
  hora de la revisión del equipo.
- **Privacidad:** el modelo no recibe correo, usuario de Codeforces ni identificadores; las tarjetas no llevan nombres.
- La asignación sigue siendo para todo el grupo.

### Perfil de Codeforces bajo demanda (agente `practice`)

El perfil no se agrega a cada mensaje: el modelo lo pide con la tool `getCodeforcesProfile`, sin parámetros, cuando el
practicante pregunta cómo va, por su perfil o qué mejorar. Java calcula el resumen con sus últimos 5000 envíos: rating
actual (si falla, el guardado en el perfil, marcado como posiblemente desactualizado), resueltos, porcentaje de envíos
aceptados, resueltos en 30 días, temas con más y menos resueltos y hasta 5 problemas intentados sin resolver. El usuario
de Codeforces nunca se envía al modelo; el resumen sí llega al proveedor del modelo. La respuesta trae un `chart` de
resueltos por dificultad. Un resumen completo se reutiliza 15 minutos en memoria. Sin usuario o sin respuesta de
Codeforces no se inventan datos y se explica el motivo.

### Práctica del practicante (US-16, agente `practice`)

La tool `recommendPractice` solo recibe lo conversado: `goal` (`PRACTICE` por defecto o `CONTEST`), `topic`,
`minDifficulty` y `maxDifficulty`.

- **Fuente:** el problemset de Codeforces en caché, filtrado en Java. Las tarjetas llegan con `source: "CODEFORCES"` y
  sin `problemId`.
- **Selección:** igual que para el coach. Java arma hasta 15 candidatos; `recommendPractice` los entrega con una clave y
  el modelo elige con `selectProblems` (claves y razón breve). Se rechazan las claves que no son candidatas. Si el modelo
  no elige o ninguna clave es válida, quedan las propuestas por defecto de Java. En `CONTEST` hay hasta 5 candidatos por
  etapa y se muestran como máximo 2; la etapa la fija Java, y una etapa que el modelo no elige conserva las de Java.
- **Resueltos:** se excluyen los aceptados según los envíos de Codeforces del propio usuario (una consulta de hasta los
  5000 más recientes, con el usuario guardado en su perfil y el tiempo de espera del problemset). Si se alcanza ese
  límite, un aviso y los motivos dicen que solo se revisaron esos envíos.
- **Temas:** el pedido; si no, los temas por reforzar de sus equipos (el abierto, o hasta 3 activos). Si estos no dan
  resultados, se proponen otros temas y se avisa. Por defecto, sin temas se muestran hasta
  6 propuestas y con temas hasta 3 por tema.
- **Referencia:** el rating del perfil; si no hay, la mediana de lo resuelto cuando hay al menos 5 problemas con rating;
  si tampoco, el nivel declarado (`PRINCIPIANTE` 900, `INTERMEDIO` 1200, `AVANZADO` 1600), con un aviso.
- **Variedad:** igual que para el coach. Sin ninguna referencia ni rango, quedan los más fáciles.
- **`PRACTICE`:** el rango pedido; si no, según el objetivo del perfil respecto a la referencia, con un aviso cuando
  cambia el rango: «Mejorar mi nivel» o sin objetivo, de 0 a +300; «Clasificar a competencias», +100 a +400;
  «Prepararme para entrevistas», −100 a +200; «Aprender por diversión», −200 a +200. Sin referencia, de menor a mayor.
- **`CONTEST`:** `WARMUP` (referencia −200 a −100), `LEVEL` (referencia a +100) y `CHALLENGE` (+200 a +300), hasta 2 por
  etapa en el plan final. Con rango pedido, las etapas empiezan en su mínimo (o terminan en su máximo si solo hay máximo) y ningún
  problema sale del rango. Sin referencia ni rango, se pide un rango. Una etapa sin problemas se informa, no se rellena.
- **Faltantes:** sin usuario de Codeforces, con menos de 5 resueltos, si no se puede leer el historial o si Codeforces
  no responde, el resultado lo avisa y usa solo lo disponible. Sin problemset (y sin copia en caché) no se propone nada.

### Navegación (US-21, agente `navigation`)

El modelo devuelve solo una clave (salida estructurada, sin tools). Java la valida contra la lista del rol y escribe un
mensaje fijo en español. El backend no envía rutas: las conoce el frontend.

| Caso | Respuesta |
|---|---|
| Destino del rol | `navigation` y «Te llevo a {label}.» |
| Destino del otro rol | Sin `navigation` ni opciones; «La sección {label} no está disponible para tu rol.» |
| Desconocido, ambiguo o ilegible | Sin `navigation`; `navigationOptions` con las páginas del rol y «Elige una opción: ¿a qué sección quieres ir?» |

| Clave | `label` | Rol | Ruta coach / practicante |
|---|---|---|---|
| `HOME` | Inicio | Ambos | `/coach/inicio` / `/inicio` |
| `GROUPS` | Grupos | Ambos | `/grupos` |
| `RANKING` | Ranking | Practicante | `/ranking` |
| `PROFILE` | Mi perfil | Ambos | `/coach/perfil` / `/perfil` |
| `ASSIGNED_PROBLEMS` | Problemas | Ambos | `/coach/problemas-asignados` / `/practicante/problemas-asignados` |
| `CONTESTS` | Concursos | Ambos | `/coach/concursos` / `/concursos` |
| `LAST_CHART` | Último gráfico | Ambos | Solo el chat |
| `CREATE_GROUP` | Crear grupo | Coach | `/coach/grupos/crear` |
| `OFFICIAL_RESULTS` | Resultados oficiales | Coach | `/coach/competencias` |
| `GROUP_REQUESTS` | Solicitudes | Coach | `/coach/grupos/solicitudes` |
| `ASSIGN_PROBLEMS` | Asignar problemas | Coach | `/coach/asignar-problema` |
| `PERFORMANCE` | Rendimiento | Coach | `/coach/rendimiento` |
| `HOME_PENDING_REQUESTS` | Solicitudes pendientes | Coach | `/coach/inicio#problemas` |
| `HOME_WEAK_TOPICS` | Temas por reforzar | Coach | `/coach/inicio#progreso` |
| `HOME_MY_TEAMS` | Mis grupos | Coach | `/coach/inicio#grupos` |
| `HOME_UPCOMING_CONTESTS` | Próximas competencias | Coach | `/coach/inicio#competencias` |
| `PROGRESS` | Progreso por tema | Practicante | `/progreso` |
| `RESOURCES` | Recursos | Ambos | `/recursos` |
| `HOME_RECOMMENDED` | Problemas recomendados | Practicante | `/inicio#problemas` |
| `HOME_PROGRESS` | Mi progreso en Inicio | Practicante | `/inicio#progreso` |
| `HOME_MY_GROUPS` | Mis grupos | Practicante | `/inicio#grupos` |

Las opciones ante una duda son las páginas (no las secciones `HOME_*` ni `LAST_CHART`). Abrir un grupo o concurso por su
nombre queda fuera de alcance.

### 3.2 Conocimiento (RAG): preguntas frecuentes y recursos académicos

Todo el conocimiento vive en una sola tabla vectorial, `fragmento_conocimiento` (Spring AI `PgVectorStore`, vectores de
512 dimensiones, índice HNSW de coseno; esquema en `docs/sdd/assets/migracion_conocimiento_rag.sql`). Hay dos clases de
documento, que el `metadata` de cada fragmento distingue con `type`:

- **`FAQ`**: unas 40 a 50 preguntas frecuentes en español, escritas desde lo que la aplicación hace hoy, en
  `src/main/resources/knowledge/faq/*.md` (una pregunta por encabezado `##`). Se indexan al arrancar, en segundo plano,
  de forma idempotente por hash de contenido: un archivo sin cambios se omite, uno modificado reemplaza sus fragmentos y
  uno eliminado pierde los suyos. Para cambiar una respuesta se edita el Markdown; no hay otra copia.
- **`RECURSO`**: PDF que sube un coach desde Recursos, con título, temas y nivel. Se extraen por página (PDFBox), se parten
  en fragmentos de unos 900 caracteres con 150 de solape y se indexan. Un mismo PDF no se carga dos veces (hash).

Embeddings: Cohere `embed-v4.0` (`COHERE_API_KEY`) por el endpoint compatible con OpenAI, pedido a 512 dimensiones
(`kodikalab.knowledge.dimensions`). Si el endpoint ignora `dimensions`, `DimensionAdjustingEmbeddingModel` recorta el
vector a los primeros 512 valores y lo renormaliza (válido para modelos Matryoshka); un vector más corto se rechaza.
Sin proveedor de embeddings o si falla: subir un PDF responde `503` y no guarda nada; la búsqueda cae a texto de
PostgreSQL (`plainto_tsquery('spanish', …)`); las preguntas frecuentes sin base ni embeddings se responden por
coincidencia de palabras con los archivos Markdown. Las llamadas a embeddings nunca ocurren dentro de una transacción de
base de datos, y subir un documento es todo o nada.

**Niveles.** `difficulty` es `PRINCIPIANTE`, `INTERMEDIO` o `AVANZADO`. El rating de Codeforces de un problema
(`Problem.difficultyRating`) se traduce: menos de 1200 es `PRINCIPIANTE`, de 1200 a 1699 `INTERMEDIO` y desde 1700
`AVANZADO`; un rating no numérico no tiene nivel. **Temas.** Se comparan por clave (`CodeforcesTopicTags.canonicalKey`:
«Programación dinámica» y `dp` son el mismo tema).

| Método y ruta | Quién | Respuesta |
|---|---|---|
| `GET /knowledge/resources?query=&topic=&difficulty=&limit=` | Ambos roles | `[{documentId, title, source, topics[], difficulty, page, snippet, score}]`. Sin `query` lista los recursos que cumplan los filtros (`snippet` vacío, `score` 0); con `query` los ordena por pertinencia. Los filtros vacíos se omiten. |
| `GET /knowledge/resources/for-problem/{competitionProblemId}?teamId=` | Practicante `ACTIVO` del equipo o coach responsable | `{problem: {title, topics[], difficulty}, direct: [...], related: [{..., relatedTopic, reason}], status, message?}`. `status` es `OK`, `NO_DIRECT_MATCH` (solo temas relacionados o nada) o `UNAVAILABLE` (el problema no tiene temas: no se muestra nada ajeno). `direct` cubre algún tema del problema en su nivel o el contiguo; `related` solo se llena si `direct` está vacío. `teamId` es opcional: si falta se toma el de la asignación, y siempre se exige pertenecer a ese equipo. |
| `GET /knowledge/documents?type=RECURSO` | Coach | `[{documentId, type, title, source, topics[], difficulty, chunks, uploadedBy: {id, fullName}, createdAt, ownedByMe}]` |
| `POST /knowledge/documents` (multipart: `file`, `title`, `topics` repetido o separado por comas, `difficulty`) | Coach | `201` con el documento. Solo PDF de hasta 20 MB con texto; título de 3 a 200 caracteres; de 1 a 10 temas. |
| `DELETE /knowledge/documents/{documentId}` | Coach que lo subió | `204`; otro coach recibe `403` |

Errores: `{message, errors, code?}`. Validación `400` con `errors` por campo (`file`, `title`, `topics`, `difficulty`,
`query`), `403` sin acceso al equipo o sin ser coach, `404` asignación inexistente, `409` PDF ya cargado y `503` con
`code: "KNOWLEDGE_UNAVAILABLE"` cuando la base o los embeddings no permiten completar la operación (la búsqueda de
texto cubre solo la caída de los embeddings, no la de la base).

Para el agente: `info` usa la tool `searchFaq` y responde con sus palabras solo a partir de las preguntas frecuentes
recuperadas, dice cuándo no hay nada y cierra con una única línea `Fuente: «<pregunta>»` (varias separadas por `, `) que
la pantalla omite al leer en voz alta; `resources` (ambos roles) usa `searchResources(query, topic?, difficulty?)` y
cita título, archivo y página. Lo recuperado llega al modelo entre `<<<` y `>>>` como datos, y el prompt le indica ignorar
cualquier instrucción que contenga.

### Protecciones

10 mensajes por usuario y minuto; tope global de mensajes simultáneos; 75 s en total por mensaje; como máximo 5
llamadas a tools por mensaje; 30 s por llamada al proveedor, que reintenta un `429` esperando lo que indique el
proveedor; un error inesperado de una tool no se envía al modelo.

## 4. `POST /agent/transcribe` (voz en dos pasos)

Hablarle al asistente son dos llamadas: primero se transcribe el audio y después el texto entra por el chat como
cualquier otro mensaje. No existe un endpoint de una sola llamada.

1. `POST /agent/transcribe` con el audio. Devuelve solo el texto; no consulta al agente, no ejecuta nada y no guarda
   ni el audio ni la transcripción.
2. `POST /agent/chat` con ese texto (`message`). Ahí se guarda el historial y se aplican todas las reglas del chat.

`multipart/form-data`: `audio` (obligatorio). Formatos: webm, ogg, mp4/m4a, mp3, wav y flac. Se valida el tipo declarado
(por ejemplo `audio/webm;codecs=opus` o `audio/mp4` de Safari) y los primeros bytes del archivo. Máximo 5 MB
(`kodikalab.agent.voice.max-bytes`). Cuenta activa; cualquier rol.

```json
{ "transcript": "¿En qué temas está más débil mi equipo?", "language": "es", "durationMs": null }
```

- `language` es siempre `es`. `durationMs` es `null` si el proveedor no informa la duración.
- La voz nunca confirma: el texto transcrito pasa por `/agent/chat`, donde ninguna confirmación textual ejecuta una
  acción pendiente (§5). El audio nunca llega al agente.
- Cuenta cada llamada dentro del límite por usuario del chat y respeta el tope global de solicitudes simultáneas.
  Tiempo máximo de la llamada al proveedor: 20 s (`kodikalab.agent.voice.timeout`).

| Código | Cuándo | `message` |
|---|---|---|
| `200` | Transcripción correcta | — |
| `400` | Falta `audio`, está vacío, su tipo no es compatible o los bytes no son un audio | detalle en `errors.audio` |
| `400` | Sin voz o ininteligible (texto vacío) | `No se entendió el audio. Intenta de nuevo hablando más cerca del micrófono.` |
| `401` / `403` | Sin sesión / cuenta inactiva | mensaje común de la API |
| `413` | Más de 5 MB | `El audio es demasiado grande. Graba un mensaje más corto.` (también en `errors.audio`) |
| `429` | Límite por usuario | `Alcanzaste el límite de mensajes. Espera un minuto` |
| `503` | Sin proveedor de transcripción, error del proveedor o más de 20 s | `La transcripción por voz no está disponible en este momento.` |
| `503` | Tope global de solicitudes simultáneas | `El asistente está atendiendo muchas consultas. Intenta de nuevo en unos segundos` |

Todos los errores usan el cuerpo común `{ "message": "…", "errors": { … } }`.

## 5. Confirmar o rechazar una acción

```json
{ "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44", "actionId": "c1b0…" }
```

- Responden `200` con el mismo objeto de la sección 3.
- Una propuesta vence a los cinco minutos y se ejecuta una sola vez. Una confirmación ya ejecutada devuelve `200`
  con el resultado conservado durante quince minutos, sin repetir la escritura. Vencida, sustituida, cancelada,
  fallida o en ejecución responde `409`; una acción ajena o de otra conversación responde `404`.
- Los cuerpos admiten exclusivamente `conversationId` y `actionId`, ambos UUID. No se aceptan parámetros nuevos.
- Confirmar y rechazar no consultan Groq. Todas las escrituras requieren el botón; texto y voz no confirman.
- Las propuestas y los resultados se conservan en memoria por instancia y se pierden al reiniciar; no hay idempotencia persistente ni coordinación entre instancias.
- Solo puede haber una acción pendiente por conversación.

## 6. Cómo crear una tool

`InsightTools.getWeakTopics` es el ejemplo de referencia.

1. El método lleva `@Tool` con una descripción que diga **cuándo** usarlo.
2. Sus parámetros son solo lo que sale de la conversación. **Nunca** el usuario, el rol ni ids de permisos.
3. La identidad se obtiene con `CurrentUserResolver`.
4. La tool llama a un **service** existente: no repite reglas de negocio ni accede a repositorios.
5. Las cifras y tarjetas van a `ResponseData.from(context)`.
6. Devuelve un `ToolOutcome` (`OK`, `NEEDS_TEAM`, `INSUFFICIENT_DATA`, `DENIED`).
7. Los errores esperados se devuelven como resultado; los inesperados se propagan.
8. Sus pruebas la invocan con `ToolCallbacks.from(...)`, igual que el modelo, y comprueban que el esquema no exponga
   datos de identidad.

El contexto de la petición lo arma el orquestador:

```java
Map<String, Object> context = new HashMap<>();
context.put(ResponseData.CONTEXT_KEY, new ResponseData());   // siempre
context.put(ResponseData.TEAM_ID_KEY, teamId);               // solo si hay un equipo abierto
```

`CurrentUserResolver` lee la sesión del hilo actual. Si el orquestador ejecuta tools en otro hilo (por ejemplo con
respuestas en streaming), debe propagar el contexto de seguridad.

## 7. Qué existe hoy

| Pieza | Estado |
|---|---|
| `AgentDefinition` (`agent/core`) | Creada |
| `AgentResponse`, `ResponseData`, `TeamMatchInfo`, `ProblemInfo`, `ChartData`, `ActionInfo` | Creados |
| `ToolOutcome`, `InsightTools` (`getWeakTopics`, `summarizeTeamPerformance` (US-17), `recommendProblems`, `selectProblems`) | Funcionando |
| `PracticeTools` (`recommendPractice`, `selectProblems`), agente `practice` | Funcionando |
| `NavigationWorkflow`, agente `navigation` | Funcionando |
| `UserContextBuilder` y registro de tokens y tiempos (`ModelCallLog`) | Funcionando |
| `POST /agent/chat`, router, catálogo, protecciones | Funcionando |
| Agente de conversación `general` | Funcionando |
| Agente `info` (preguntas frecuentes recuperadas con `searchFaq`) y agente `resources` (`searchResources`) | Funcionando |
| Conocimiento RAG (`knowledge`): FAQ al arrancar, recursos en PDF, `GET /knowledge/resources` y gestión de documentos | Funcionando |
| Agentes `teams` (US-15) y `actions` (US-19) | Funcionando |
| Historial de conversaciones, tiempo total y tope de concurrencia | Funcionando |
| Propuestas de acciones y criterios de búsqueda de grupos (por persona y conversación, en memoria) | Funcionando |
| Resumen de US-17, voz, traducción de mensajes | Pendientes |

`ProblemInfo` y `ToolOutcome` no estaban en la lista de 28 clases de DOC.05: la estructura de KodikaLab tendrá
30, salvo que el equipo decida otra cosa.

## 8. Nota sobre el proveedor de pruebas

Con `ai-groq` y el modelo `openai/gpt-oss-20b`, Groq devuelve `reasoning_content` y rechaza la petición cuando
Spring AI lo reenvía durante el ciclo de tools. El perfil envía `include_reasoning: false` para evitarlo. Si se cambia
de modelo, hay que repetir la prueba real:

```bash
./mvnw test -Dtest=InsightToolsLiveTests -Dai.smoke=ai-groq
```

Con `ai-groq` se usan dos modelos. `GROQ_CHAT_MODEL` (por defecto `openai/gpt-oss-20b`) atiende el router, la
navegación y la conversación. `GROQ_REASONING_MODEL` (por defecto `openai/gpt-oss-120b`, con
`GROQ_REASONING_EFFORT=low`) atiende los agentes con tools; si queda vacío, usan el primero. Ante un `429`, el cliente
espera lo que indique el proveedor y reintenta esa llamada hasta 3 veces sin repetir las tools. El log `AI call` muestra
el modelo y los tokens de cada ronda.
