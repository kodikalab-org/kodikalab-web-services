# 05 - Architecture

## Decisión arquitectónica

KodikaLab mantiene un **monolito modular simple**: una aplicación Spring Boot, un proyecto Maven y una base PostgreSQL, con paquetes internos por dominio. No son microservicios ni se requiere una arquitectura hexagonal completa para cada módulo.

Fuente de diseño vigente:

```text
docs/sdd/assets/oficial.erd
docs/sdd/04-database-model.md
```

`auth`/`users` implementa `usuario` y `profiles` implementa `coach`/`practicante` (US-03). `teams`, `problems` y `competitions` mapean el resto de tablas visibles del ERD (ver "Estructura de los módulos plantilla"); US-11 agrega consultas públicas en sus servicios. `analytics` implementa el ranking y conserva su último resultado válido en la extensión aprobada `ranking_equipo_actual`. `assignments` implementa la asignación y la vista de problemas asignados (US-07 y US-08) sin tablas propias, coordinando por servicios públicos. `ai` sigue como diseño objetivo.

## Módulos y propiedad del modelo oficial

| Módulo | Tablas / conceptos del ERD | Responsabilidad |
| --- | --- | --- |
| `auth` | Usa la cuenta `usuario`, sin ser dueño de su persistencia | Registro, login, respuesta de identidad y autenticación futura |
| `users` | `usuario` | Cuenta base, correo, hash, rol, estado y fecha de registro |
| `profiles` | `coach`, `practicante` | Perfiles de rol, datos académicos/competitivos y handles definidos por el ERD |
| `teams` | `grupo_estudio`, `practicante_grupo` | Coach responsable, grupos, cupos, horario descriptivo, membresías y solicitudes |
| `problems` | `problema`, `tema`, `problema_tema`, `material` | Catálogo, clasificación y biblioteca/recursos |
| `knowledge` | `fragmento_conocimiento` (extensión aprobada, tabla de Spring AI `PgVectorStore`; sin entidad JPA) | Conocimiento del asistente (RAG): preguntas frecuentes de la plataforma indexadas al arrancar y recursos académicos en PDF que carga el coach; búsqueda semántica con respaldo de texto; recursos por problema asignado (reutiliza `assignments`) |
| `competitions` | `competencia`, `competencia_problema`, `resolucion_problema`, `Categoria`, `resultado_oficial_competencia` (extensión aprobada US-13) | Evento del grupo, problemas del evento, resoluciones, scoreboard y resultados oficiales confirmados/pendientes |
| `assignments` | Capacidad funcional; sin tablas genéricas propias en este ERD (US-07 y US-08 implementadas) | Asigna problemas del catálogo a las competencias del equipo (`competencia_problema`) y expone los problemas asignados con el estado personal; coordina `competitions`, `problems` y `teams` por sus servicios; no recrear tablas retiradas sin diseño aprobado |
| `analytics` | Lecturas derivadas y `ranking_equipo_actual` (extensión aprobada US-11) | Ranking, su último resultado válido y cobertura por tema (US-12); no dueño de entidades transaccionales ajenas |
| `ai` | Capacidad funcional; sin tablas propias en este ERD | Asistencia inteligente; cualquier persistencia adicional requiere definición |
| `security` | JWT, filtro de autenticación, errores 401/403 | Componentes transversales; las reglas por rol viven en `config.SecurityConfig` |
| `config` | Beans Spring | Configuración general, sin lógica de negocio |
| `common` | Excepciones y tipos transversales | Componentes compartidos, sin dependencia de módulos de negocio |

`Categoria` se mapea en `competitions` (como en `09-component-diagram.md`) y engloba únicamente al grupo de estudio: 1:1 con `grupo_estudio`, según `oficial.erd`. Las incidencias de metadatos del ERD están registradas en `04-database-model.md`.

## Nombres y estructura

US-14 agrega `IndependentProgressService` como coordinador de registro y avance por equipo. Reutiliza el
servicio público de resoluciones de `competitions`, el servicio de membresías de `teams` y el cálculo de US-11.
`IndependentProgressController` y su handler tienen alcance propio. No agrega entidades, repositories,
tablas ni relaciones, ni modifica cálculos de otras historias. Ver [US-14](16-us14-avance-independiente.md).

US-13 incorpora `competitions.officialresult` con entidad, repository y Service/ServiceImpl, DTOs propios y
endpoints en `CompetitionController`. El servicio consulta el repositorio de competencias del mismo módulo,
`StudyGroupService` para autorizar al coach responsable y `CurrentUserResolver` para la sesión. El handler
de errores tiene alcance exclusivo a ese controller. No modifica los cálculos ni componentes de US-11/US-12.
Contrato y persistencia: [15-us13-resultados-oficiales.md](15-us13-resultados-oficiales.md).

Las clases adoptan los **nombres en español del diagrama de clases** (página "CODIGO" del drawio). **Los valores de enums están en español en Java, HTTP y SQL** y se persisten con `@Enumerated(EnumType.STRING)`, sin conversores.

| Diagrama de clases (objetivo) | Clase Java actual | Tabla |
| --- | --- | --- |
| `Usuario` | `users.User` | `usuario` |
| `Practicante` | `profiles.practitioner.PractitionerProfile` | `practicante` |
| `Coach` | `profiles.coach.CoachProfile` | `coach` |
| `GrupoEstudio` | `teams.studygroup.StudyGroup` | `grupo_estudio` |
| `PracticanteGrupo` | `teams.groupmembership.GroupMembership` | `practicante_grupo` |
| `Competencia` | `competitions.competition.Competition` | `competencia` |
| `CompetenciaProblema` | `competitions.competitionproblem.CompetitionProblem` | `competencia_problema` |
| `ResultadoCompetencia` | `competitions.problemresolution.ProblemResolution` | `resolucion_problema` |
| `Categoria` | `competitions.category.Category` | `categoria` |
| `Problema` | `problems.problem.Problem` | `problema` |
| `Tema` | `problems.topic.Topic` | `tema` |
| `ProblemaTema` | `problems.problemtopic.ProblemTopic` | `problema_tema` |
| `Material` | `problems.material.Material` | `material` |

Repositorios, servicios y controllers siguen el mismo nombre (`GrupoEstudioRepository`, `GrupoEstudioService`,
`GrupoEstudioController`...), como en `09-component-diagram.md`. Los enums se nombran también en español
(`Rol`, `EstadoCuenta`, `NivelCompetitivo`...) y sus valores no cambian. **El renombrado del código está
pendiente de ejecutar**; hasta entonces el código conserva los nombres en inglés de la columna central.
El alcance para paquetes de módulo, rutas HTTP y claves JSON se define antes de ejecutar el renombrado.

Las tablas y columnas físicas siguen el ERD. Los identificadores físicos se mapean **exactamente como aparecen en el ERD**. Por ejemplo, `users.User` corresponde a `usuario`, no a una tabla inventada `users`.

```text
com.kodika.kodikalab
├── auth
├── users
├── profiles
├── teams
├── problems
├── assignments
├── competitions
├── analytics
├── ai
├── security
├── config
└── common
```

Para los módulos pequeños basta reunir clases relacionadas y un paquete `dto`. No crear capas adicionales por costumbre.

Estructura implementada de auth/users:

```text
users/
├── User.java                 # @Table(name = "usuario")
├── Role.java                 # PRACTICANTE / COACH
├── UserStatus.java           # ACTIVO / SUSPENDIDO
├── UserRepository.java       # Tipo de ID coherente con SERIAL/INT
└── UserService.java          # Frontera pública de persistencia

auth/
├── AuthController.java
├── AuthService.java
├── AuthServiceImpl.java
├── AuthExceptionHandler.java
└── dto/
    ├── RegisterRequest.java
    ├── LoginRequest.java
    └── AuthResponse.java
```

Los perfiles `Coach` / `Practitioner` pertenecen al ámbito `profiles`, con PK compartida `usuario_id`. La creación de perfiles con sus datos obligatorios requiere su propio contrato; no se agrega automáticamente a la adaptación de cuentas base.

Estructura implementada de profiles (US-03). Es **un solo módulo**: los subpaquetes `practitioner` y `coach` ordenan su interior, pero comparten el endpoint `/users/me` y sus piezas transversales en la raíz del módulo. No son módulos independientes ni deben depender entre sí.

```text
profiles/
├── ProfileController.java            # GET/PUT /users/me, despacha según el rol de la sesión
├── CurrentUserResolver.java          # Usuario de la sesión (401 si no hay)
├── ProfileRequestReader.java         # Convierte y valida el body según el rol
├── ProfileExceptionHandler.java
├── ProfileValidationException.java
├── practitioner/
│   ├── PractitionerProfile.java      # @Table(name = "practicante")
│   ├── PractitionerLevel.java
│   ├── PractitionerProfileRepository.java
│   ├── PractitionerProfileService.java
│   ├── PractitionerProfileServiceImpl.java
│   ├── dto/
│   └── integration/                  # Cliente de la API pública de Codeforces
└── coach/
    ├── CoachProfile.java             # @Table(name = "coach")
    ├── CoachProfileRepository.java
    ├── CoachProfileService.java
    ├── CoachProfileServiceImpl.java
    └── dto/
```

### Estructura de los módulos plantilla

Generados desde las tablas visibles de `oficial.erd`, con **una carpeta por entidad** dentro de cada módulo
(mismo patrón que `profiles/coach` y `profiles/practitioner`). Cada carpeta contiene la entidad, sus enums, su
repositorio y su servicio plantilla; el controller del módulo vive en la raíz. No tienen lógica: los servicios
solo reciben su repositorio y los controllers no declaran endpoints, por eso sus rutas siguen devolviendo `404`.

```text
teams/                         /api/teams
├── StudyGroupController
├── studygroup/                StudyGroup (grupo_estudio), GroupStatus, GroupVisibility,
│                              StudyGroupRepository, StudyGroupService, StudyGroupServiceImpl
└── groupmembership/           GroupMembership (practicante_grupo), MembershipStatus, TeamRole,
                               GroupMembershipRepository, GroupMembershipService, GroupMembershipServiceImpl

competitions/                  /api/competitions
├── CompetitionController
├── competition/               Competition (competencia), CompetitionAccessType, PenaltyRule,
│                              CompetitionStatus, CompetitionRepository, CompetitionService(Impl)
├── competitionproblem/        CompetitionProblem (competencia_problema), Repository, Service(Impl)
├── problemresolution/         ProblemResolution (resolucion_problema), Verdict, Repository, Service(Impl)
└── category/                  Category (Categoria), Repository, Service(Impl)

problems/                      /api/problems
├── ProblemController
├── problem/                   Problem (problema), SourcePlatform, Repository, Service(Impl)
├── topic/                     Topic (tema), Repository, Service(Impl)
├── problemtopic/              ProblemTopic + ProblemTopicId (problema_tema), Repository, Service(Impl)
└── material/                  Material (material), ResourceType, Repository, Service(Impl)
```

Cada historia declara su operación en el servicio de la entidad, la implementa en `XxxServiceImpl`, agrega el
endpoint al controller del módulo con su contrato en `03-api-contracts.md`, y crea sus DTOs en `<entidad>/dto`
y su `@RestControllerAdvice`, siguiendo el patrón de `profiles`. `ErdSchemaIntegrationTests` verifica que el
esquema generado coincida con el ERD.

Para módulos que crezcan se permite refinar capas internas, sin obligar a migrar todo el proyecto.

## Reglas de dependencia

- Controllers delegan en servicios y no acceden a repositories.
- Cada módulo controla sus repositories y sus entidades.
- `auth` obtiene cuentas mediante el servicio público `users.UserService`, no mediante `UserRepository`.
- Un módulo usa servicios públicos o abstracciones claras de otro; no atraviesa sus repositories internos.
- DTOs permanecen en el módulo que los usa.
- Entidades no dependen de controllers, servicios ni DTOs.
- `common` no depende de módulos de negocio.
- `security` y `config` implementan preocupaciones técnicas, no reglas de negocio.

Registro/login no requieren un `AuthRepository`: no existe una entidad persistente propia de autenticación en el ERD. La autenticación es sin estado: el token JWT identifica la cuenta en cada petición y no se persiste nada.

## Relaciones justificadas por el ERD

En el monolito, las asociaciones JPA pueden cruzar módulos si respetan las relaciones oficiales:

- `Coach` y `Practitioner` referencian `User` con PK/FK compartida.
- `StudyGroup` referencia a `Coach`, no directamente a cualquier `User`.
- `GroupMembership` referencia a `StudyGroup` y `Practitioner`.
- `Competition` pertenece a un `StudyGroup`.
- `CompetitionProblem` relaciona `Competition` y `Problem`.
- `ProblemResolution` relaciona un problema de competencia y una membresía, sujeto a resolver las inconsistencias de metadatos del ERD.
- `Material` puede asociarse a un `Problem` o no tenerlo para representar biblioteca libre.

No deducir una asociación nueva solo de un nombre de columna ni introducir columnas discriminadoras/IDs adicionales no presentes en el diseño.

## API y módulos

Se conserva el prefijo `/api` y las rutas funcionales inglesas. El nombre físico de una tabla no impone renombrar el endpoint.

| Ruta | Módulo / estado |
| --- | --- |
| `/auth/**` | `auth`; registro/login persisten en `usuario` según el ERD nuevo |
| `/users/**` | Propuesta pendiente de `users` / `profiles`; no publicada |
| `/teams/**` | `teams`; US04, US05 y US06 implementadas (grupos, borradores, solicitudes, aclaraciones y membresías); requieren token Bearer y rol según la operación |
| `/problems`, `/problems/codeforces/{import,search}`, `/problems/assign`, `/problems/assigned/**` | Catálogo (`problems`) y US-07/US-08 (`assignments`) implementadas; requieren token Bearer. `/problems/{id}/submit` y `/problems/{id}/resources` siguen pendientes |
| `/analytics/teams/{teamId}/standings` | US-11 implementada; requiere sesión y permisos del equipo |
| `/analytics/teams/{teamId}/weaknesses` | US-12 implementada; requiere sesión del coach responsable con cuenta activa |
| `/assistant/**` | Propuesta pendiente de `ai`; no publicada |

Las rutas pendientes se conservan únicamente como contratos propuestos. Los controllers plantilla de `problems` y `competitions` que aún no declaran endpoints no aparecen en Swagger; sus solicitudes devuelven `404`, no una respuesta ficticia de éxito.

## Migración por alcance

1. Actualizar primero el SDD con los diagramas y marcar diferencias frente al código.
2. Implementar la lógica de cada módulo solo en su historia, con pruebas y Postman.
3. No modificar código de equipos, competencias, catálogo o perfiles fuera de la tarea correspondiente.
4. El scaffolding legacy sin lógica fue retirado por autorización explícita; no restaurarlo para simular funcionalidades. Las plantillas del ERD actual no exponen endpoints hasta su historia. Revisar dependencias y avisar antes de nuevas eliminaciones.
5. No ejecutar migraciones sobre datos reales ni confiar en `ddl-auto=update` para renombrar tablas o convertir valores.
6. Validar en PostgreSQL aislado y ejecutar `./mvnw clean compile` tras cambios Java.

Todas las tablas del ERD tienen entidad JPA; solo `usuario`, `coach` y `practicante` tienen lógica. Quitar clases no elimina tablas ni migra datos existentes. La limpieza está documentada en `12-source-cleanup.md`.
