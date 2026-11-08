# ADR-0013: Спецификация API — OpenAPI 3.1 code-first (springdoc), закоммиченный файл и проверка в сборке
- Статус: Accepted
- Дата: 2026-11-08
- Фича: F-002 (действует для всех последующих фич с HTTP API)

## Контекст
Требование пользователя: группе frontend нужен файл с описанием API (Swagger/OpenAPI), чтобы понимать, какие эндпоинты
реализованы. Уточнения оркестратора:
- файл спецификации OpenAPI 3 лежит в репозитории; frontend берёт его из `main`, **не запуская** приложение;
- в файле — все реализованные эндпоинты: операции, схемы запросов/ответов, коды и тела ошибок ProblemDetail
  (формат ADR-0008), примеры, схема аутентификации bearer (ADR-0009) — по мере появления;
- файл не должен расходиться с кодом: `./gradlew build` падает при расхождении;
- Swagger UI — необязательное удобство, в эксплуатации по умолчанию выключен.

Состояние на момент решения (main, 1.0.7): реализованы `GET /api/v1/legal-documents/current`,
`GET /api/v1/legal-documents/{versionId}` (F-002/T02) и `GET /actuator/health`; T04–T06 добавят регистрацию,
подтверждение email, вход/выход и `GET /api/v1/account/me`. Стек — Spring Boot 4.1.2, Web MVC, Jackson 3, Kotlin 2.3.21.
Сборка требует Docker (Testcontainers, ADR-0007) — любой `@SpringBootTest` поднимает полный контекст с PostgreSQL.

Проверено по Maven Central (2026-11-08): `org.springdoc:springdoc-openapi-starter-webmvc-ui` **3.2.0** — родительский POM
`spring-boot-starter-parent` **4.1.2** (ровно версия проекта); линия 2.x — для Boot 3. springdoc 3.2.0 тянет
`swagger-core-jakarta` 2.2.55 (Jackson 2 для собственной сериализации моделей), `swagger-ui` 5.34.0 (webjar) и
**`spring-boot-validation`** (→ `hibernate-validator`) транзитивно. По умолчанию springdoc 3 генерирует OpenAPI **3.1**.

## Решение
1. **Code-first: источник правды — код контроллеров и DTO**, спецификацию генерирует **springdoc-openapi 3.2.0**
   (`org.springdoc:springdoc-openapi-starter-webmvc-ui`, версия `springdoc` в каталоге). Транзитивный
   `org.springframework.boot:spring-boot-validation` **исключается** (`exclude(group = "org.springframework.boot",
   module = "spring-boot-validation")`): Bean Validation в проекте не используется (ADR-0008), аннотации
   `jakarta.validation` остаются на classpath через `swagger-core` и запрещены в коде detekt `ForbiddenImport`.
   Если springdoc без модуля не стартует — исключение снимается, запрет импорта остаётся (фиксируется в «Реализации» задачи).
2. **Закоммиченный файл:** `docs/api/openapi.yaml` — OpenAPI **3.1** (`springdoc.api-docs.version: openapi_3_1` задано явно,
   чтобы обновление springdoc не сменило версию формата молча), YAML, ключи отсортированы
   (`springdoc.writer-with-order-by-keys: true`), окончания строк LF (`.gitattributes` уже задаёт `eol=lf`).
   Файл генерируется, руками не редактируется. Frontend берёт его из `main` (путь и ссылка — в README).
3. **Детерминизм файла** (иначе проверка флакает или файл меняется при каждом слиянии):
   - `info.version` — версия контракта `v1` (константа, совпадает с префиксом `/api/v1`), **не** версия приложения
     из `version.properties` (она меняется при каждом слиянии, ADR-0006); `info.title = "auto-statistic API"`;
   - `servers` — один относительный `url: /` (иначе springdoc подставит `http://localhost:<случайный порт>`);
   - у каждой операции явный `operationId` (camelCase, уникальный) и `tags` — без автогенерируемых суффиксов `_1`;
   - `springdoc.default-produces-media-type: application/json` (вместо `*/*`).
4. **Проверка в сборке** — спецификация `com.autostatistic.shared.api.OpenApiSpecificationTest` (входит в `test` → `build`):
   `@SpringBootTest(RANDOM_PORT)` с `springdoc.api-docs.enabled=true` получает `GET /v3/api-docs.yaml` и сравнивает
   текст с `docs/api/openapi.yaml` (оба нормализованы: `\r\n` → `\n`, ровно один завершающий `\n`). Нет файла или есть
   расхождение ⇒ тест падает с сообщением: путь файла, первая отличающаяся строка (номер, ожидалось/получено) и команда
   регенерации `./gradlew updateOpenApiSpec` (Windows: `gradlew.bat updateOpenApiSpec`).
   - Gradle-задача **`updateOpenApiSpec`** (тип `Test`, группа `documentation`) запускает **только** эту спецификацию
     с системным свойством `openapi.spec.update=true`: тест записывает сгенерированный текст в файл и проходит.
     `outputs.upToDateWhen { false }`. Обычный `test` в режим записи не переходит никогда.
   - Путь файла передаётся в тестовую JVM системным свойством `openapi.spec.path` (абсолютный путь из
     `layout.projectDirectory`), файл объявлен входом задачи `test` (`inputs.files(...)`, `PathSensitivity.RELATIVE`) —
     правка файла перезапускает тесты, а не берётся из кеша Gradle.
5. **Что описывается и как:**
   - все эндпоинты `/api/**` (springdoc сканирует контроллеры); **actuator не включается** (`springdoc.show-actuator: false`
     задано явно): это эксплуатационный контракт Spring Boot, а не API для веб-интерфейса; его формат меняется с версией Boot;
   - аннотации `io.swagger.v3.oas.annotations.*` — **только в слое `api`** (контроллеры, DTO) и в `shared.api`;
     domain/application о спецификации не знают;
   - ошибки: общие схемы `ProblemDetail` (`type` uri, `title`, `status` — обязательны; `detail`, `instance`, `code`) и
     `ValidationProblemDetail` (`allOf ProblemDetail` + обязательные `code`, `errors[]` из `FieldError {field, code, message}`)
     описываются классами-схемами в `shared.api`; каждая операция документирует **все** статусы 2xx/4xx, которые возвращает
     по замыслу, с `application/problem+json` и примером на каждый `code`; `400` у операций с JSON-телом —
     `oneOf [ValidationProblemDetail, ProblemDetail]` (второе — стандартный ответ Spring на синтаксически битый JSON);
     `500` не документируется;
   - DTO запросов по ADR-0008 имеют nullable-поля, поэтому обязательность для клиента задаётся явно
     `@field:Schema(requiredMode = REQUIRED)`; ответы — по nullability Kotlin (springdoc читает её через `kotlin-reflect`);
   - аутентификация (с F-002/T06): схема `bearerAuth` (`type: http`, `scheme: bearer`, `bearerFormat: opaque`);
     требование `bearerAuth` и ответ `401 unauthenticated` проставляются операциям **автоматически** `OpenApiCustomizer`'ом
     по тому же списку публичных путей, что использует `SecurityConfiguration` (один источник правды; ручная разметка не нужна).
6. **Swagger UI и `/v3/api-docs` выключены по умолчанию** (`springdoc.api-docs.enabled: false`,
   `springdoc.swagger-ui.enabled: false` в `application.yaml`); включены только в профиле `local`
   (`http://localhost:8080/swagger-ui.html`) и в спецификации-проверке. С F-002/T06 пути документации попадают в публичные
   пути Spring Security **только** при `springdoc.api-docs.enabled=true`.
7. **Правило процесса** (conventions, «API-спецификация»): любой новый или изменённый эндпоинт отражается в
   `docs/api/openapi.yaml` в той же задаче; пункт в чек-листе ревью кода.

## Последствия
- (+) Файл не может разойтись с кодом по операциям, путям, параметрам и схемам DTO — сборка красная; регенерация одной командой.
- (+) Frontend получает файл из `main` без запуска backend и Docker; можно генерировать клиента (openapi-typescript, orval и т.п.).
- (+) Diff файла в PR показывает изменения контракта — удобно ревьюеру и frontend.
- (−) Коды и тела ошибок, примеры описываются аннотациями вручную: тест ловит расхождение **файла с аннотациями**, но не
  аннотаций с фактическим поведением. Компенсация — правило ревью и HTTP-тесты задач, которые проверяют реальные коды;
  автоматическая сверка ответов со спецификацией (валидатор запросов/ответов) — отдельным ADR при необходимости.
- (−) Контроллеры обрастают аннотациями; примеры выносятся в `const val` (объекты `…ApiExamples` в `api`-пакете контекста).
- (−) Новая зависимость с транзитивным `swagger-core` (Jackson 2 рядом с Jackson 3 Boot) и webjar Swagger UI (~несколько МБ в jar);
  обновление springdoc — только на версию, собранную против текущего Boot (родительский POM), с регенерацией файла.
- (−) Ещё один Spring-контекст в тестах (другие свойства) — несколько секунд к сборке.
- (−) Обновление springdoc/swagger-core может поменять форматирование файла без изменения API — регенерировать в той же задаче.

## Рассмотренные альтернативы
- **Design-first: файл пишется руками, код сверяется с ним** (openapi-generator — генерация Kotlin-интерфейсов контроллеров,
  либо валидатор запросов/ответов в HTTP-тестах). Контракт первичен и удобен frontend заранее, но: генератор Spring для
  Boot 4/Jackson 3 и Kotlin-стиля проекта (nullable DTO, `Either`-маппинг) требует шаблонов; второй источник правды
  о DTO; ручная правка YAML на каждую задачу. Для одной команды backend, где frontend потребляет уже реализованное, —
  дороже без выигрыша.
- **Ручной файл без проверки** — расходится с кодом при первой же правке; не выполняет требование «сборка падает».
- **`org.springdoc.openapi-gradle-plugin` (`generateOpenApiDocs`)** — запускает приложение отдельным процессом (`bootRun`):
  нужны БД и все переменные окружения, медленно, сам по себе не сравнивает с закоммиченным файлом и не входит в `build`.
  Тест на Testcontainers даёт то же без отдельного запуска.
- **Сравнение семантическое (разбор YAML в дерево)** вместо текстового — устойчивее к форматированию, но файл тогда может
  отличаться от генерируемого байт-в-байт, а diff в сообщении менее нагляден. Текст с нормализацией EOL + сортировка ключей
  детерминированы; формат меняется только при обновлении springdoc.
- **Spring REST Docs + `restdocs-api-spec`** — спецификация из тестов (точные примеры), но сторонний плагин с неясной
  поддержкой Boot 4 и отдельный сниппет на каждый тест.
- **OpenAPI 3.0** вместо 3.1 — шире поддержка старыми генераторами, но 3.1 — умолчание springdoc 3, совместим с JSON Schema
  и поддерживается актуальными инструментами frontend. Пересмотреть, если инструмент frontend не понимает 3.1
  (переключается одним свойством + регенерация).
- **Только `springdoc-openapi-starter-webmvc-api` без UI** — меньше jar, но пропадает удобство локальной отладки; UI
  выключен в эксплуатации свойством.
