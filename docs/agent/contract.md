# Contrato del agente de KodikaLab (F1.2)

Este documento fija lo que backend y frontend construyen. Hoy funciona **`POST /agent/chat`** con los agentes
`insights` (temas dÃ©biles y recomendaciÃ³n para coaches), `practice` (prÃ¡ctica del practicante), `teams` (US-15),
`actions` (US-19), `navigation` y `general`; el estado de cada pieza estÃ¡ en la secciÃ³n 7.

## 1. Reglas generales

- Base: `/api/agent`. Todos los endpoints requieren `Authorization: Bearer <JWT>`.
- La identidad y el rol salen del token. NingÃºn cuerpo ni parÃ¡metro acepta el id del usuario.
- Cada usuario accede solo a sus conversaciones. Una conversaciÃ³n ajena responde `404`.
- Idioma: `Accept-Language` con `es-419` (por defecto) o `en-US`.
- Errores: el mismo cuerpo que el resto de la API, `{"message": "...", "errors": {}}`.

## 2. Endpoints

| MÃ©todo y ruta | Para quÃ© | Responsable |
|---|---|---|
| `POST /agent/chat` | Enviar un mensaje de texto | MatÃ­as (F2.1) |
| `POST /agent/voice` | Enviar audio | MatÃ­as (F6.2) |
| `GET /agent/conversations?page=0&size=20` | Listar mis conversaciones, la mÃ¡s reciente primero (ver Â§3.1) | Historial |
| `GET /agent/conversations/{id}` | Ver los mensajes de una conversaciÃ³n | Historial |
| `PATCH /agent/conversations/{id}` | Cambiar el tÃ­tulo `{ "title": "â€¦" }` | Historial |
| `DELETE /agent/conversations/{id}` | Borrar una conversaciÃ³n y sus mensajes (`204`) | Historial |
| `POST /agent/confirm` | Ejecutar la acciÃ³n pendiente | Luciano (F4.1) |
| `POST /agent/reject` | Descartar la acciÃ³n pendiente | Luciano (F4.1) |
| `GET /agent/knowledge/search?q=` | Ver quÃ© fragmentos recupera el RAG (acceso restringido) | Sergio (F5.5) |

## 3. `POST /agent/chat`

```json
{
  "message": "Â¿En quÃ© temas estÃ¡ mÃ¡s dÃ©bil mi equipo?",
  "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44",
  "teamId": 7
}
```

| Campo | Obligatorio | Regla |
|---|---|---|
| `message` | SÃ­ | De 1 a 1000 caracteres, sin contar espacios en los extremos |
| `conversationId` | No | Si se omite, se crea una conversaciÃ³n (tÃ­tulo: el inicio del primer mensaje) y su id vuelve en la respuesta. Si se envÃ­a, debe ser una conversaciÃ³n propia: si no existe o es de otra persona, `404` sin llamar al modelo |
| `teamId` | No | Equipo abierto en la aplicaciÃ³n; entero positivo |

**QuÃ© equipo se usa:**

1. Si el usuario nombra un equipo, se busca entre **sus** equipos (sin distinguir mayÃºsculas ni tildes). Gana sobre
   `teamId`.
2. Si no nombra ninguno, se usa `teamId`.
3. Si no hay `teamId`, el nombre no coincide o coincide con varios, el agente pregunta. Nunca elige otro equipo.

`teamId` no da permisos: el service comprueba que el usuario pueda consultar ese equipo.

### Respuesta `200`

Un solo objeto. `conversationId`, `agent` y `message` estÃ¡n siempre. Los demÃ¡s bloques **solo aparecen cuando hay
datos**.

```json
{
  "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44",
  "agent": "insights",
  "message": "El tema con menor cobertura es ProgramaciÃ³n dinÃ¡mica.",
  "chart": {
    "title": "Cobertura por tema",
    "unit": "%",
    "labels": ["ProgramaciÃ³n dinÃ¡mica", "Grafos"],
    "values": [25.00, 60.00]
  }
}
```

| Campo | Tipo | Contenido |
|---|---|---|
| `agent` | texto | `teams`, `insights`, `practice`, `navigation`, `actions`, `info` o `general` (conversaciÃ³n) |
| `teams` | lista | `groupId`, `name`, `expectedLevel`, `sessionSchedule`, `maxCapacity`, `activeMembers` y `full` (mismo cÃ¡lculo que `GET /teams`; la bÃºsqueda solo ofrece grupos con cupo), `differences` (vacÃ­a = coincidencia exacta) |
| `problems` | lista | `problemId`, `title`, `url`, `topic`, `difficulty`, `reason`, `source` (`CATALOG` o `CODEFORCES`) y `stage` (`WARMUP`, `LEVEL` o `CHALLENGE`; **se omite** fuera de un plan de concurso) |
| `chart` | objeto | `title`, `unit`, `labels`, `values` (un valor por etiqueta) |
| `action` | objeto | `actionId`, `type`, `summary`, `expiresAt` (ISO 8601 con zona), `status` |
| `navigation` | objeto | `destination` (clave) y `label`: el frontend debe ir a ese destino |
| `navigationOptions` | lista | Mismos campos que `navigation`: opciones cuando no queda claro adÃ³nde ir |

El `message` de `general` puede usar un Markdown mÃ­nimo: pÃ¡rrafos, listas, `**negrita**`, cÃ³digo en lÃ­nea y bloques de
cÃ³digo. No envÃ­a HTML, pero el frontend igual debe tratarlo como texto no confiable.

El frontend **no calcula cifras**: dibuja lo que recibe.

### Errores

| CÃ³digo | CuÃ¡ndo |
|---|---|
| `400` | Cuerpo invÃ¡lido o campo fuera de regla (detalle en `errors`) |
| `401` | Sin token o token invÃ¡lido |
| `403` | La cuenta no estÃ¡ activa (el mensaje del `403` se muestra tal cual) |
| `404` | La conversaciÃ³n no existe o es de otro usuario |
| `429` | Se superÃ³ el lÃ­mite de mensajes por persona (Â«Alcanzaste el lÃ­mite de mensajes. Espera un minutoÂ») **o** el proveedor de IA agotÃ³ su cupo aun tras los reintentos (Â«El proveedor de IA recibiÃ³ demasiadas consultas. Espera unos segundos e intÃ©ntalo de nuevoÂ») |
| `503` | El proveedor de IA no responde o estÃ¡ desactivado (Â«El asistente de IA no estÃ¡ disponible. Intenta mÃ¡s tardeÂ»), o el asistente estÃ¡ saturado (Â«El asistente estÃ¡ atendiendo muchas consultas. Intenta de nuevo en unos segundosÂ») |
| `504` | El mensaje superÃ³ el tiempo total (75 s, configurable): Â«El asistente tardÃ³ demasiado en responder. Intenta con una pregunta mÃ¡s concreta.Â» No se hacen mÃ¡s llamadas al proveedor |

Todos los errores usan el cuerpo `{ "message": "â€¦", "errors": {} }`.

**Enrutamiento por rol:** el router solo recibe los agentes permitidos para el rol del usuario; ademÃ¡s, el cÃ³digo y
cada tool vuelven a comprobar el rol. Una consulta propia de otro rol **no** es un error HTTP. Cuando ningÃºn agente
corresponde o el elegido no tiene tools, responde el agente `general` con `200`: conversa, sabe el rol de la persona y
avisa si la funciÃ³n no estÃ¡ disponible. `general` no tiene tools: no consulta datos de la plataforma ni ejecuta
acciones.

**Contexto del usuario:** el backend agrega al prompt de `insights` y `practice` un resumen corto del usuario
autenticado. Practicante: nivel, rating, objetivo y temas por reforzar, cuando existen. Coach: nivel esperado e
integrantes activos del equipo abierto. Nunca incluye nombres, correos, cÃ³digos ni usuarios de Codeforces. Si no se
puede armar, el chat sigue sin Ã©l.

**MediciÃ³n:** por cada llamada al modelo se registra el paso (`router`, `agent`, `conversation` o `navigation`), el
agente, los tokens de entrada y salida si el proveedor los informa, el tiempo y si fallÃ³. Nunca el texto.

**Historial:** cada intercambio (mensaje y respuesta completa) se guarda por persona en `conversacion_agente` y
`mensaje_agente`; la respuesta estructurada completa queda en `payload` para volver a dibujar tarjetas, grÃ¡ficos y
navegaciÃ³n. Se guarda solo cuando el mensaje se respondiÃ³ con Ã©xito. Al modelo (router, agentes y navegaciÃ³n) se envÃ­an
los Ãºltimos 10 turnos de la conversaciÃ³n, con un tope de 6000 caracteres (se descartan primero los mÃ¡s antiguos). Las
conversaciones que solo existÃ­an en el navegador no se migran. Si el agente pregunta de quÃ© equipo se trata, hay que
repetir la solicitud completa con su nombre.

**Tiempo y concurrencia:** cada mensaje tiene un tiempo total (`kodikalab.agent.deadline`, 75 s) que cubre router,
rondas de tools y reintentos; se comprueba antes de cada llamada al modelo. AdemÃ¡s de los 10 mensajes por persona y
minuto hay un tope global de mensajes simultÃ¡neos (`kodikalab.agent.max-concurrent`, 8): al llenarse responde `503`.
El agente `info` responde Â«Â¿CÃ³mo uso KodikaLab?Â» con una guÃ­a estÃ¡tica de la plataforma por rol
(`prompts/platform.md`).

Los criterios de bÃºsqueda de grupos (`teams`, US-15) y las propuestas de acciones (`actions`, US-19) se guardan en memoria por
persona **y** conversaciÃ³n: otra persona u otra conversaciÃ³n no las ve ni puede confirmarlas. Continuar una conversaciÃ³n
por su `conversationId` conserva el borrador; los turnos guardados viajan tambiÃ©n al agente `actions`.

### 3.1 Historial: formas JSON

`GET /agent/conversations` (`page` desde 0; `size` de 1 a 50):

```json
{ "content": [ { "id": "7f2câ€¦", "title": "Â¿QuÃ© es una colaâ€¦", "createdAt": "2026-11-29T19:00:00-05:00",
                 "updatedAt": "2026-11-29T19:05:00-05:00" } ],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1 }
```

`GET /agent/conversations/{id}`:

```json
{ "id": "7f2câ€¦", "title": "â€¦", "createdAt": "â€¦", "updatedAt": "â€¦",
  "messages": [
    { "id": 1, "role": "USER", "content": "Hola", "createdAt": "â€¦" },
    { "id": 2, "role": "ASSISTANT", "content": "Holaâ€¦", "createdAt": "â€¦",
      "response": { "conversationId": "7f2câ€¦", "agent": "general", "message": "Holaâ€¦" } } ] }
```

`response` (solo en `ASSISTANT`) es la misma respuesta de `POST /agent/chat`. `PATCH` recibe `{ "title": "â€¦" }` (1 a 120
caracteres, `400` si estÃ¡ vacÃ­o) y devuelve el resumen (`id`, `title`, `createdAt`, `updatedAt`). Un `id` ajeno,
inexistente o que no es UUID responde `404` `{ "message": "La conversaciÃ³n no existe" }`.

### RecomendaciÃ³n de problemas para un coach (US-16)

- **Temas:** los de menor cobertura (hasta 5), o el tema que pida el coach.
- **Dificultad:** el rango pedido; si no, desde la mediana de lo que el equipo resolviÃ³ hasta 300 puntos mÃ¡s; sin
  historial con dificultad, de menor a mayor.
- **Fuente:** primero el catÃ¡logo, sin problemas ya asignados al equipo. Si no alcanza para 3 por tema, Codeforces. Un
  problema de Codeforces llega sin `problemId`: hay que importarlo (`POST /problems/codeforces/import`) antes de
  asignarlo.
- **Resueltos por el equipo:** se consulta en Codeforces el historial (hasta 5000 envÃ­os) de cada integrante activo. Un
  problema que ya resolviÃ³ la mitad o mÃ¡s de los integrantes revisados se descarta; si lo resolvieron menos, su motivo
  dice cuÃ¡ntos, sin nombres ni usuarios. Los historiales se guardan 1 hora en memoria (se pierde al reiniciar). Pasados
  20 segundos no se empiezan consultas nuevas y, tras 2 fallos seguidos de Codeforces, se deja de consultar. Si no se
  revisÃ³ a todos, un aviso lo dice; la siguiente peticiÃ³n continÃºa con los pendientes.
- **Variedad:** el rango se parte en tramos y se toma un problema al azar de cada uno, asÃ­ los candidatos y las
  propuestas por defecto no son siempre los mÃ¡s fÃ¡ciles. Sin dificultad mÃ¡xima, se reparte entre los mÃ¡s fÃ¡ciles (hasta
  el triple de lo necesario).
- **SelecciÃ³n:** Java arma hasta unos 15 candidatos (repartidos entre los temas, al menos 3 por tema). `recommendProblems`
  los entrega al modelo con una clave (`C1`, `C2`â€¦), tema, dificultad, tÃ­tulo y fuente, sin enlaces; el modelo elige con
  `selectProblems` (claves y una razÃ³n breve). Java rechaza las claves que no son candidatas. Las tarjetas y sus datos
  salen de Java; la razÃ³n del modelo (mÃ¡ximo 200 caracteres) se agrega despuÃ©s de la de Java. Si el modelo no elige o
  ninguna clave es vÃ¡lida, se muestran las propuestas por defecto (hasta 3 por tema).
- **Temas en Codeforces:** sus etiquetas estÃ¡n en inglÃ©s; una tabla en el backend relaciona los nombres en espaÃ±ol
  (por ejemplo, Â«GrafosÂ» â†’ `graphs`, Â«ProgramaciÃ³n dinÃ¡micaÂ» â†’ `dp`) ignorando mayÃºsculas y tildes. Un nombre fuera de
  la tabla solo coincide si es igual a la etiqueta.
- **AsignaciÃ³n:** el chat no asigna. El coach marca las tarjetas y usa Â«Asignar seleccionadosÂ» en la aplicaciÃ³n.
- Sin datos suficientes, sin opciones o sin acceso, no se propone nada y el mensaje explica la condiciÃ³n.

### Perfil de Codeforces bajo demanda (agente `practice`)

El perfil no se agrega a cada mensaje: el modelo lo pide con la tool `getCodeforcesProfile`, sin parÃ¡metros, cuando el
practicante pregunta cÃ³mo va, por su perfil o quÃ© mejorar. Java calcula el resumen con sus Ãºltimos 5000 envÃ­os: rating
actual (si falla, el guardado en el perfil, marcado como posiblemente desactualizado), resueltos, porcentaje de envÃ­os
aceptados, resueltos en 30 dÃ­as, temas con mÃ¡s y menos resueltos y hasta 5 problemas intentados sin resolver. El usuario
de Codeforces nunca se envÃ­a al modelo; el resumen sÃ­ llega al proveedor del modelo. La respuesta trae un `chart` de
resueltos por dificultad. Un resumen completo se reutiliza 15 minutos en memoria. Sin usuario o sin respuesta de
Codeforces no se inventan datos y se explica el motivo.

### PrÃ¡ctica del practicante (US-16, agente `practice`)

La tool `recommendPractice` solo recibe lo conversado: `goal` (`PRACTICE` por defecto o `CONTEST`), `topic`,
`minDifficulty` y `maxDifficulty`.

- **Fuente:** el problemset de Codeforces en cachÃ©, filtrado en Java. Las tarjetas llegan con `source: "CODEFORCES"` y
  sin `problemId`.
- **SelecciÃ³n:** igual que para el coach. Java arma hasta 15 candidatos; `recommendPractice` los entrega con una clave y
  el modelo elige con `selectProblems` (claves y razÃ³n breve). Se rechazan las claves que no son candidatas. Si el modelo
  no elige o ninguna clave es vÃ¡lida, quedan las propuestas por defecto de Java. En `CONTEST` hay hasta 5 candidatos por
  etapa y se muestran como mÃ¡ximo 2; la etapa la fija Java, y una etapa que el modelo no elige conserva las de Java.
- **Resueltos:** se excluyen los aceptados segÃºn los envÃ­os de Codeforces del propio usuario (una consulta de hasta los
  5000 mÃ¡s recientes, con el usuario guardado en su perfil y el tiempo de espera del problemset). Si se alcanza ese
  lÃ­mite, un aviso y los motivos dicen que solo se revisaron esos envÃ­os.
- **Temas:** el pedido; si no, los temas por reforzar de sus equipos (el abierto, o hasta 3 activos). Si estos no dan
  resultados, se proponen otros temas y se avisa. Por defecto, sin temas se muestran hasta
  6 propuestas y con temas hasta 3 por tema.
- **Referencia:** el rating del perfil; si no hay, la mediana de lo resuelto cuando hay al menos 5 problemas con rating;
  si tampoco, el nivel declarado (`PRINCIPIANTE` 900, `INTERMEDIO` 1200, `AVANZADO` 1600), con un aviso.
- **Variedad:** igual que para el coach. Sin ninguna referencia ni rango, quedan los mÃ¡s fÃ¡ciles.
- **`PRACTICE`:** el rango pedido; si no, segÃºn el objetivo del perfil respecto a la referencia, con un aviso cuando
  cambia el rango: Â«Mejorar mi nivelÂ» o sin objetivo, de 0 a +300; Â«Clasificar a competenciasÂ», +100 a +400;
  Â«Prepararme para entrevistasÂ», âˆ’100 a +200; Â«Aprender por diversiÃ³nÂ», âˆ’200 a +200. Sin referencia, de menor a mayor.
- **`CONTEST`:** `WARMUP` (referencia âˆ’200 a âˆ’100), `LEVEL` (referencia a +100) y `CHALLENGE` (+200 a +300), hasta 2 por
  etapa en el plan final. Con rango pedido, las etapas empiezan en su mÃ­nimo (o terminan en su mÃ¡ximo si solo hay mÃ¡ximo) y ningÃºn
  problema sale del rango. Sin referencia ni rango, se pide un rango. Una etapa sin problemas se informa, no se rellena.
- **Faltantes:** sin usuario de Codeforces, con menos de 5 resueltos, si no se puede leer el historial o si Codeforces
  no responde, el resultado lo avisa y usa solo lo disponible. Sin problemset (y sin copia en cachÃ©) no se propone nada.

### NavegaciÃ³n (US-21, agente `navigation`)

El modelo devuelve solo una clave (salida estructurada, sin tools). Java la valida contra la lista del rol y escribe un
mensaje fijo en espaÃ±ol. El backend no envÃ­a rutas: las conoce el frontend.

| Caso | Respuesta |
|---|---|
| Destino del rol | `navigation` y Â«Te llevo a {label}.Â» |
| Destino del otro rol | Sin `navigation` ni opciones; Â«La secciÃ³n {label} no estÃ¡ disponible para tu rol.Â» |
| Desconocido, ambiguo o ilegible | Sin `navigation`; `navigationOptions` con las pÃ¡ginas del rol y Â«Elige una opciÃ³n: Â¿a quÃ© secciÃ³n quieres ir?Â» |

| Clave | `label` | Rol | Ruta coach / practicante |
|---|---|---|---|
| `HOME` | Inicio | Ambos | `/coach/inicio` / `/inicio` |
| `GROUPS` | Grupos | Ambos | `/grupos` |
| `RANKING` | Ranking | Practicante | `/ranking` |
| `PROFILE` | Mi perfil | Ambos | `/coach/perfil` / `/perfil` |
| `ASSIGNED_PROBLEMS` | Problemas | Ambos | `/coach/problemas-asignados` / `/practicante/problemas-asignados` |
| `CONTESTS` | Concursos | Ambos | `/coach/concursos` / `/concursos` |
| `LAST_CHART` | Ãšltimo grÃ¡fico | Ambos | Solo el chat |
| `CREATE_GROUP` | Crear grupo | Coach | `/coach/grupos/crear` |
| `OFFICIAL_RESULTS` | Resultados oficiales | Coach | `/coach/competencias` |
| `GROUP_REQUESTS` | Solicitudes | Coach | `/coach/grupos/solicitudes` |
| `ASSIGN_PROBLEMS` | Asignar problemas | Coach | `/coach/asignar-problema` |
| `PERFORMANCE` | Rendimiento | Coach | `/coach/rendimiento` |
| `HOME_PENDING_REQUESTS` | Solicitudes pendientes | Coach | `/coach/inicio#problemas` |
| `HOME_WEAK_TOPICS` | Temas por reforzar | Coach | `/coach/inicio#progreso` |
| `HOME_MY_TEAMS` | Mis grupos | Coach | `/coach/inicio#grupos` |
| `HOME_UPCOMING_CONTESTS` | PrÃ³ximas competencias | Coach | `/coach/inicio#competencias` |
| `PROGRESS` | Progreso por tema | Practicante | `/progreso` |
| `RESOURCES` | Recursos | Ambos | `/recursos` (la pÃ¡gina todavÃ­a no es funcional) |
| `HOME_RECOMMENDED` | Problemas recomendados | Practicante | `/inicio#problemas` |
| `HOME_PROGRESS` | Mi progreso en Inicio | Practicante | `/inicio#progreso` |
| `HOME_MY_GROUPS` | Mis grupos | Practicante | `/inicio#grupos` |

Las opciones ante una duda son las pÃ¡ginas (no las secciones `HOME_*` ni `LAST_CHART`). Abrir un grupo o concurso por su
nombre queda fuera de alcance.

### Protecciones

10 mensajes por usuario y minuto; tope global de mensajes simultÃ¡neos; 75 s en total por mensaje; como mÃ¡ximo 5
llamadas a tools por mensaje; 30 s por llamada al proveedor, que reintenta un `429` esperando lo que indique el
proveedor; un error inesperado de una tool no se envÃ­a al modelo.

## 4. `POST /agent/voice`

`multipart/form-data`: `audio` (obligatorio, mÃ¡ximo 5 MB), `conversationId` y `teamId` (opcionales).

```json
{
  "transcript": "Â¿En quÃ© temas estÃ¡ mÃ¡s dÃ©bil mi equipo?",
  "response": { "conversationId": "â€¦", "agent": "insights", "message": "â€¦" },
  "audio": null
}
```

- `audio` es base64 solo si el backend tiene texto a voz. En modo gratuito es `null` y el navegador lee
  `response.message`.
- Con una acciÃ³n pendiente, el audio **no llega al agente**: la voz nunca confirma.
- Audio vacÃ­o o ininteligible: `400`.

## 5. Confirmar o rechazar una acciÃ³n

```json
{ "conversationId": "7f2c1d9e-5b0a-4c3f-9a51-2f6f0d1b8e44", "actionId": "c1b0â€¦" }
```

- Responden `200` con el mismo objeto de la secciÃ³n 3.
- Una propuesta vence a los cinco minutos y se ejecuta una sola vez. Una confirmaciÃ³n ya ejecutada devuelve `200`
  con el resultado conservado durante quince minutos, sin repetir la escritura. Vencida, sustituida, cancelada,
  fallida o en ejecuciÃ³n responde `409`; una acciÃ³n ajena o de otra conversaciÃ³n responde `404`.
- Los cuerpos admiten exclusivamente `conversationId` y `actionId`, ambos UUID. No se aceptan parÃ¡metros nuevos.
- Confirmar y rechazar no consultan Groq. Todas las escrituras requieren el botÃ³n; texto y voz no confirman.
- Las propuestas y los resultados se conservan en memoria por instancia y se pierden al reiniciar; no hay idempotencia persistente ni coordinaciÃ³n entre instancias.
- Solo puede haber una acciÃ³n pendiente por conversaciÃ³n.

## 6. CÃ³mo crear una tool

`InsightTools.getWeakTopics` es el ejemplo de referencia.

1. El mÃ©todo lleva `@Tool` con una descripciÃ³n que diga **cuÃ¡ndo** usarlo.
2. Sus parÃ¡metros son solo lo que sale de la conversaciÃ³n. **Nunca** el usuario, el rol ni ids de permisos.
3. La identidad se obtiene con `CurrentUserResolver`.
4. La tool llama a un **service** existente: no repite reglas de negocio ni accede a repositorios.
5. Las cifras y tarjetas van a `ResponseData.from(context)`.
6. Devuelve un `ToolOutcome` (`OK`, `NEEDS_TEAM`, `INSUFFICIENT_DATA`, `DENIED`).
7. Los errores esperados se devuelven como resultado; los inesperados se propagan.
8. Sus pruebas la invocan con `ToolCallbacks.from(...)`, igual que el modelo, y comprueban que el esquema no exponga
   datos de identidad.

El contexto de la peticiÃ³n lo arma el orquestador:

```java
Map<String, Object> context = new HashMap<>();
context.put(ResponseData.CONTEXT_KEY, new ResponseData());   // siempre
context.put(ResponseData.TEAM_ID_KEY, teamId);               // solo si hay un equipo abierto
```

`CurrentUserResolver` lee la sesiÃ³n del hilo actual. Si el orquestador ejecuta tools en otro hilo (por ejemplo con
respuestas en streaming), debe propagar el contexto de seguridad.

## 7. QuÃ© existe hoy

| Pieza | Estado |
|---|---|
| `AgentDefinition` (`agent/core`) | Creada |
| `AgentResponse`, `ResponseData`, `TeamMatchInfo`, `ProblemInfo`, `ChartData`, `ActionInfo` | Creados |
| `ToolOutcome`, `InsightTools` (`getWeakTopics`, `recommendProblems`, `selectProblems`) | Funcionando |
| `PracticeTools` (`recommendPractice`, `selectProblems`), agente `practice` | Funcionando |
| `NavigationWorkflow`, agente `navigation` | Funcionando |
| `UserContextBuilder` y registro de tokens y tiempos (`ModelCallLog`) | Funcionando |
| `POST /agent/chat`, router, catÃ¡logo, protecciones | Funcionando |
| Agente de conversaciÃ³n `general` | Funcionando |
| Agente `info` (guÃ­a estÃ¡tica de la plataforma) | Funcionando |
| Agentes `teams` (US-15) y `actions` (US-19) | Funcionando |
| Historial de conversaciones, tiempo total y tope de concurrencia | Funcionando |
| Propuestas de acciones y criterios de bÃºsqueda de grupos (por persona y conversaciÃ³n, en memoria) | Funcionando |
| Resumen de US-17, RAG, voz, traducciÃ³n de mensajes | Pendientes |

`ProblemInfo` y `ToolOutcome` no estaban en la lista de 28 clases de DOC.05: la estructura de KodikaLab tendrÃ¡
30, salvo que el equipo decida otra cosa.

## 8. Nota sobre el proveedor de pruebas

Con `ai-groq` y el modelo `openai/gpt-oss-20b`, Groq devuelve `reasoning_content` y rechaza la peticiÃ³n cuando
Spring AI lo reenvÃ­a durante el ciclo de tools. El perfil envÃ­a `include_reasoning: false` para evitarlo. Si se cambia
de modelo, hay que repetir la prueba real:

```bash
./mvnw test -Dtest=InsightToolsLiveTests -Dai.smoke=ai-groq
```

Con `ai-groq` se usan dos modelos. `GROQ_CHAT_MODEL` (por defecto `openai/gpt-oss-20b`) atiende el router, la
navegaciÃ³n y la conversaciÃ³n. `GROQ_REASONING_MODEL` (por defecto `openai/gpt-oss-120b`, con
`GROQ_REASONING_EFFORT=low`) atiende los agentes con tools; si queda vacÃ­o, usan el primero. Ante un `429`, el cliente
espera lo que indique el proveedor y reintenta esa llamada hasta 3 veces sin repetir las tools. El log `AI call` muestra
el modelo y los tokens de cada ronda.



