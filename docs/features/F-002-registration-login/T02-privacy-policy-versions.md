# F-002/T02: Версии политики конфиденциальности и согласия

| Поле        | Значение                         |
|-------------|----------------------------------|
| Статус      | DONE                             |
| Фича        | [F-002](./feature.md)            |
| Тип         | feature                          |
| Зависит от  | F-002/T01                        |
| Оценка      | M                                |
| Круг правок | 0                                |

<!-- ============ product-manager ============ -->
## Описание
Для регистрации по 152-ФЗ нужны два документа с версиями (PRD FR-PD-3): политика конфиденциальности и согласие
на обработку персональных данных. Юридические тексты пока не готовы, пользователь отложил их (PRD O3). Поэтому
документы — это настраиваемая сущность с текстом-заглушкой, и реальные тексты позже подключаются без изменения кода.

Допущение: новые версии публикует оператор через конфигурацию или загрузку данных при развёртывании. API
и админки для этого в MVP нет.

## Критерии приёмки
- [x] AC-1: Given приложение без настроенных текстов, When запрошены текущие версии документов без входа, Then
  возвращаются оба документа: тип (политика / согласие), идентификатор версии, дата вступления в силу, текст-заглушка
  и признак «заглушка».
- [x] AC-2: Given оператор добавил новую версию политики через конфигурацию и перезапустил приложение, When
  запрошены текущие версии, Then политика возвращается в новой версии, а предыдущая версия сохранена и доступна
  по идентификатору.
- [x] AC-3: Given опубликованная версия, When оператор пытается изменить её текст, сохранив тот же идентификатор,
  Then изменение не применяется и в лог пишется понятная ошибка. Опубликованная версия неизменяема (Допущение),
  потому что на неё ссылаются согласия пользователей.
- [x] AC-4: Given запрос версии по несуществующему идентификатору, When он отправлен, Then ответ «не найдено».
- [x] AC-5: Given документы, When запрошены без аутентификации, Then они доступны: это публичная информация (FR-SES-3).

## Открытые вопросы
- (нет) Реальные тексты — PRD O3, отложено пользователем.

<!-- ============ architect ============ -->
## Технический план
Решение — [architecture.md](./architecture.md) (API, «Модель данных» → `legal_document_version`, «Доменная модель» →
`legal.domain`), ошибки и формат ProblemDetail — [ADR-0008](../../architecture/adr/ADR-0008-arrow-errors-as-values.md).
Задача вводит Arrow и первый общий код `shared`.

- **Зависимости:** `io.arrow-kt:arrow-core` (версия `arrow = "2.2.2.1"` в каталоге — не новее, ADR-0008);
  `testImplementation` `io.kotest:kotest-assertions-arrow` (без версии, `kotest-bom`).
- **Модули / пакеты:**
  - `shared.api.ApiProblems` — фабрика ProblemDetail проекта: `fun problem(status: HttpStatus, code: String, title: String, detail: String): ProblemDetail`
    (`type = URI("urn:auto-statistic:problem:$code")`, свойство `code`); в T04 добавится `validation(errors)`.
  - `shared.infrastructure.ClockConfiguration` — `@Bean fun clock(): Clock = Clock.systemUTC()`; константа зоны бизнеса
    `BusinessTime.ZONE = ZoneId.of("Europe/Moscow")` (`shared.domain`, NFR-2).
  - `legal.domain`: `LegalDocumentType`, `LegalDocumentVersionId` (smart-конструктор `parse(raw): Either<InvalidVersionId, LegalDocumentVersionId>`,
    regex `^[a-z0-9][a-z0-9.-]{0,63}$`), `LegalDocument`, `currentOf(...)`, `planSync(...)`, `SyncPlan`, `SyncConflict`,
    `LegalDocumentError.NotFound` — сигнатуры в architecture.md.
  - `legal.application`:
    - `LegalDocumentQueries` — `fun current(): CurrentLegalDocuments` (`privacyPolicy`, `consent`; «сегодня» —
      `LocalDate.now(clock.withZone(BusinessTime.ZONE))`), `fun byId(raw: String): Either<LegalDocumentError, LegalDocument>`
      (неверный формат id ⇒ `NotFound`). Используется T04 для проверки версий.
    - `LegalDocumentSynchronizer.synchronize(configured: List<LegalDocumentDefinition>)` — разбор определений → `planSync` →
      вставка `toInsert` → лог ERROR по каждому конфликту → проверка, что для обоих типов есть текущая версия
      (иначе `IllegalStateException("No current PRIVACY_POLICY version: add app.legal.documents entry with effective-from <= today")`
      — старт падает).
    - Порт `LegalDocumentRepository { findAll(); findById(id); findCurrent(type, today); insertIfAbsent(doc, publishedAt) }`.
  - `legal.infrastructure`:
    - `LegalDocumentsProperties` — `@ConfigurationProperties("app.legal")` `data class(val documents: List<Definition>)`,
      `Definition(id: String, type: LegalDocumentType, effectiveFrom: LocalDate, stub: Boolean, textLocation: Resource)`;
      текст читается из `Resource` в UTF-8.
    - `LegalDocumentStartupSync : SmartInitializingSingleton` — вызывает синхронизацию после создания всех бинов (Flyway
      уже выполнен) и до старта веб-сервера.
    - `JdbcLegalDocumentRepository` — `JdbcClient`; вставка `INSERT … ON CONFLICT DO NOTHING` (два экземпляра,
      стартующие одновременно, не падают; конфликты определяет `planSync` до вставки).
  - `legal.api.LegalDocumentController` — `GET /api/v1/legal-documents/current`, `GET /api/v1/legal-documents/{versionId}`,
    DTO `LegalDocumentResponse(type, versionId, effectiveFrom, text, stub)`, `CurrentLegalDocumentsResponse(documents)`;
    `Left(NotFound)` ⇒ `404 legal-document-not-found` через `ApiProblems`.
- **Конфигурация** (`application.yaml`):
  ```yaml
  app.legal.documents:
    - id: privacy-policy-stub-1
      type: PRIVACY_POLICY
      effective-from: 2026-01-01
      stub: true
      text-location: classpath:legal/privacy-policy-stub-1.md
    - id: personal-data-consent-stub-1
      type: PERSONAL_DATA_CONSENT
      effective-from: 2026-01-01
      stub: true
      text-location: classpath:legal/personal-data-consent-stub-1.md
  ```
  Файлы `src/main/resources/legal/*.md` — текст-заглушка на русском («Текст-заглушка. Юридический текст … будет
  опубликован владельцем сервиса»). Оператор добавляет версию внешним файлом (`--spring.config.additional-location=…`),
  повторяя в списке прежние версии (списки в Boot заменяются целиком; не перечисленные в конфигурации версии остаются в БД —
  синхронизация только добавляет). Это описывается в `README.md` (раздел «Документы политики и согласия»).
- **Модель данных / миграции:** `V002__legal_document_version.sql` — таблица, `UNIQUE (type, effective_from)`, `CHECK`-и
  и триггер `legal_document_version_immutable` (`BEFORE UPDATE OR DELETE`, `RAISE EXCEPTION 'legal_document_version is immutable'`)
  по architecture.md.
- **API-контракт:** см. architecture.md, раздел «API» (`LegalDocument`, `404 legal-document-not-found`).
- **Правила синхронизации (`planSync`):** id есть в БД и все поля (`type`, `effectiveFrom`, `content`, `stub`) совпадают ⇒
  пропуск; id есть, но поле отличается ⇒ `ChangedPublishedVersion(id, fields)` (лог ERROR: `Legal document version '<id>' is
  already published and immutable; configured change of [content] ignored`); новый id с занятой парой `(type, effectiveFrom)`
  ⇒ `DuplicateEffectiveDate`; неверный id/пустой текст ⇒ `InvalidDefinition`. Конфликт не роняет старт.
- **Тесты:**
  - unit `LegalDocumentVersionIdTest`, `PlanSyncTest` (все ветки правил), `CurrentOfTest` (будущая дата не текущая; из двух
    прошедших — более поздняя).
  - `LegalDocumentApiTest` (общий контейнер): AC-1 — оба типа, все поля, `stub = true`; AC-4 — `404` с `code =
    legal-document-not-found` и для несуществующего, и для синтаксически неверного id; AC-5 — без заголовка `Authorization`.
  - `LegalDocumentVersioningTest` (собственный контейнер, `AppRunner`): первый запуск — умолчания; AC-2 — второй запуск с
    `--spring.config.additional-location=classpath:legal-versioning/v2.yaml` (полный список: две заглушки + `privacy-policy-2`
    с `effective-from: 2026-06-01`; списки Boot заменяются целиком, поэтому через `--app.legal.documents[2]…` не задавать) ⇒
    `current` отдаёт `privacy-policy-2`, `privacy-policy-stub-1` доступна по id; AC-3 — третий запуск с
    `legal-versioning/changed.yaml` (у `privacy-policy-stub-1` другой `text-location`) ⇒ в `LogCapture` ERROR с id,
    текст в БД прежний, приложение запущено и отвечает. Управляемое время не нужно — все даты в прошлом.
  - `JdbcLegalDocumentRepositoryTest`: прямой `UPDATE`/`DELETE` строки ⇒ исключение (триггер).
- **Риски:** глобальное состояние документов в общем контейнере — тесты, добавляющие версии, только на собственном контейнере
  (иначе «текущая» версия меняется для других тестов); дата `effective-from` сравнивается с московской датой.
  Опубликованная заглушка неизменяема: реальные тексты подключаются **новыми** версиями с новым id (`stub: false`),
  а не правкой файлов-заглушек.

<!-- ============ tech-lead ============ -->
## Ревью плана
- Вердикт: **READY**
- Декомпозиция и AC: вертикальный срез (миграция → домен → синхронизация → публичный API), AC-1…AC-5 покрыты тестами,
  неизменяемость защищена и в приложении (`planSync`), и в БД (триггер). Согласовано с ADR-0007/0008.
- Замечания (не блокируют, учесть при реализации):
  - [minor] Оценка S занижена: домен + синхронизация при старте + репозиторий + контроллер + миграция + 5 спецификаций — это M.
    → Поправить оценку на M (на план не влияет).
  - [minor] `planSync`: не описаны конфликты внутри самой конфигурации — два определения с одним `id` и два новых определения
    с одной парой `(type, effectiveFrom)`. → Считать их `InvalidDefinition`/`DuplicateEffectiveDate` и покрыть в `PlanSyncTest`.
  - [minor] Не указано поведение, если `text-location` не читается (файла нет). → Падать при старте с понятным сообщением
    (ошибка конфигурации оператора, как при отсутствии текущей версии) и зафиксировать это в README; если выбрано иначе —
    описать в «Отклонениях».
  - [minor] `LegalDocumentQueries.current()` возвращает не-null, а `findCurrent` — nullable: без `!!`, через
    `checkNotNull(...) { "No current … version" }` (инвариант гарантирован синхронизацией при старте).
  - [minor] `LegalDocumentApiTest` (AC-4) — проверить и `instance` (= путь запроса) в ProblemDetail: это часть формата ADR-0008,
    и T02 — первая задача, которая его вводит.

<!-- ============ kotlin-backend-developer ============ -->
## Реализация
- **Изменённые файлы:**
  - сборка: `gradle/libs.versions.toml` (`arrow = "2.2.2.1"`, `arrow-core`, `kotest-assertions-arrow`), `build.gradle.kts`;
  - shared: `shared/domain/BusinessTime.kt`, `shared/api/ApiProblems.kt`, `shared/infrastructure/ClockConfiguration.kt`,
    `shared/infrastructure/MissingDatabaseSettingsFailureAnalyzer.kt` (техдолг T01);
  - legal: `legal/domain/LegalDocument.kt` (`LegalDocumentType`, `LegalDocumentVersionId`, `InvalidVersionId`, `LegalDocument`,
    `LegalDocumentError`, `currentOf`), `legal/domain/SyncPlan.kt` (`LegalDocumentDefinition`, `LegalDocumentField`, `SyncConflict`,
    `SyncPlan`, `planSync`), `legal/application/{LegalDocumentRepository, LegalDocumentQueries, LegalDocumentSynchronizer}.kt`,
    `legal/infrastructure/{LegalDocumentsProperties, LegalDocumentStartupSync, JdbcLegalDocumentRepository}.kt`,
    `legal/api/LegalDocumentController.kt`;
  - `AutoStatisticApplication.kt` (`@ConfigurationPropertiesScan`), `application.yaml` (`app.legal.documents`),
    `src/main/resources/legal/{privacy-policy-stub-1, personal-data-consent-stub-1}.md`,
    `db/migration/V002__legal_document_version.sql`;
  - `README.md` — раздел «Документы политики и согласия»; `feature.md` — статус T02.
- **Что сделано:**
  - Таблица `legal_document_version` (PK `id` + `CHECK` формата id, `CHECK` типа и непустого текста,
    `UNIQUE (type, effective_from)`), триггер `legal_document_version_immutable` (`BEFORE UPDATE OR DELETE`, `RAISE EXCEPTION`).
  - Синхронизация при старте (`SmartInitializingSingleton`): определения из `app.legal.documents` (текст из `text-location`,
    UTF-8) → `planSync` → `insertIfAbsent` (`ON CONFLICT DO NOTHING`) → ERROR в лог по каждому конфликту (старт не падает) →
    проверка текущей версии обоих типов на московскую дату (`IllegalStateException` — старт падает).
  - Публичный API `GET /api/v1/legal-documents/current` и `GET /api/v1/legal-documents/{versionId}`;
    `404 legal-document-not-found` через `ApiProblems` (и для несуществующего, и для синтаксически неверного id; `instance`
    проставляет Spring MVC).
  - Minor ревью плана:
    - оценка → M;
    - конфликты внутри конфигурации: повтор `id` ⇒ `InvalidDefinition` (берётся первое определение, повторы отклоняются, в т.ч.
      идентичные); две новые версии с одной парой `(type, effectiveFrom)` ⇒ вторая `DuplicateEffectiveDate`; оба случая в `PlanSyncTest`;
    - нечитаемый `text-location` ⇒ старт падает: `IllegalStateException("Cannot read text of legal document version '<id>' from
      text-location <ресурс>: …")`, описано в README, покрыто `LegalDocumentVersioningTest`;
    - `LegalDocumentQueries.current()` — `checkNotNull(repository.findCurrent(...)) { "No current … version" }`, без `!!`;
    - `LegalDocumentApiTest` проверяет ProblemDetail целиком, включая `instance` = путь запроса и `Content-Type: application/problem+json`.
  - Техдолг ревью кода T01 (`MissingDatabaseSettingsFailureAnalyzer`):
    - срабатывает только при сбое DataSource: в цепочке причин есть `BeanCreationException` бина `dataSource` (нет/неверный URL)
      **или** `SQLException` (подключение не удалось — сценарий «задан URL, не задан `DB_PASSWORD`», где бин `dataSource` создаётся
      и падает Flyway при подключении). Посторонние ошибки старта не подменяются; обход цепочки ограничен 64 уровнями;
    - вместо `runCatching` — `catch (IllegalArgumentException)` (так `getProperty` сообщает о неразрешимом плейсхолдере);
    - `missingDatabaseVariables` (и новый `isDataSourceFailure`) — `internal`.
- **Тесты** (`gradlew.bat clean build` — зелёный, 79 тестов, 0 пропущено/упало; ktlint и detekt чисты; нужен Docker):
  - unit: `legal/domain/LegalDocumentVersionIdTest` (допустимые/недопустимые id, граница 64/65 символов),
    `legal/domain/PlanSyncTest` (12 кейсов: вставка, пропуск совпадающих, insert-only, изменение опубликованной — по одному и всем
    полям, занятая дата в БД и внутри конфигурации, разные типы на одну дату, неверный id, пустой текст, повтор id),
    `legal/domain/CurrentOfTest` (будущая не текущая, из двух прошедших — поздняя, «сегодня» включительно, другой тип),
    `legal/application/LegalDocumentSynchronizerTest` (in-memory порт: публикация с `Instant` из `Clock`, конфликт не роняет,
    московская дата, нет текущей версии ⇒ `IllegalStateException`);
    `MissingDatabaseSettingsFailureAnalyzerTest` — фикстура приведена к реальной цепочке (`BeanCreationException("dataSource")`),
    +3 кейса (посторонний сбой не анализируется, `SQLException` в цепочке анализируется, распознавание сбоя DataSource).
  - интеграционные: `legal/api/LegalDocumentApiTest` (общий контейнер; AC-1, AC-4, AC-5), `legal/LegalDocumentVersioningTest`
    (собственный контейнер, `AppRunner`: умолчания → AC-2 `v2.yaml` → AC-3 `changed.yaml` + `LogCapture`; нечитаемый
    `text-location` ⇒ ошибка старта), `legal/infrastructure/JdbcLegalDocumentRepositoryTest` (собственный контейнер через
    `DedicatedPostgresConfiguration`: вставка/повтор, занятая дата, `findCurrent`, `UPDATE`/`DELETE`/`TRUNCATE` ⇒ исключение).
    Ресурсы: `src/test/resources/legal-versioning/{v2, changed, missing-text}.yaml` и тексты к ним.
  - Запуск: `gradlew.bat clean build` (или `gradlew.bat test --tests "com.autostatistic.legal.*"`).
- **Отклонения от плана:**
  - `planSync(stored, configured: List<LegalDocumentDefinition>)` — вместо `configured: List<LegalDocument>` из architecture.md:
    разбор id и проверка текста перенесены в `planSync`, иначе `InvalidDefinition(index, reason)` и повтор id нельзя определить
    в одной чистой функции. `LegalDocumentDefinition` (сырой id, тип, дата, текст, stub) — в `legal.domain`, синхронизатор
    принимает её же, как в плане.
  - `LegalDocumentError.NotFound(id: String)` — сырой id, т.к. синтаксически неверный id тоже даёт `NotFound`.
  - Проверка текущих версий в синхронизаторе — доменной `currentOf` по `findAll()` после вставки (а не `findCurrent`), чтобы
    `currentOf` была использована в приложении; результат тот же.
  - Сверх плана: триггер `legal_document_version_no_truncate` (`BEFORE TRUNCATE`, тот же `RAISE EXCEPTION`) — строчный триггер
    не защищает от `TRUNCATE`; `CHECK` формата id в БД (architecture.md указывает формат колонки `id`).
  - `ON CONFLICT DO NOTHING` без цели конфликта (как в плане): и PK, и `UNIQUE (type, effective_from)` при одновременном старте
    двух экземпляров означают «версию уже опубликовал сосед»; отступление от умолчания conventions прокомментировано в репозитории.
  - `effectiveFrom` в `LegalDocumentsProperties` — с `@DateTimeFormat(iso = DATE)` для однозначного разбора даты из YAML.
  - `@ConfigurationPropertiesScan` на `AutoStatisticApplication` вместо точечного `@EnableConfigurationProperties` — для
    всех будущих `*Properties` (T03, T04, T07).

<!-- ============ tech-lead ============ -->
## Ревью кода
- Вердикт: **IN_TESTING** (круг 0; 0 blocker, 0 major, 4 minor)
- Проверено: `git diff main...F-002/T02` (1 коммит `2615143`, всё по задаче закоммичено), `gradlew.bat clean build` —
  зелёный, 79 тестов PASSED, ktlint/detekt чисты. AC-1…AC-5 реализованы и покрыты тестами: `LegalDocumentApiTest`
  (AC-1/4/5, ProblemDetail целиком с `instance`), `LegalDocumentVersioningTest` (AC-2/3 на собственном контейнере, `LogCapture`),
  триггер — `JdbcLegalDocumentRepositoryTest`. Слои соблюдены (domain — только Arrow и `shared.domain`), `!!` нет, `when`
  исчерпывающие без `else`, SQL только с именованными параметрами, время через `Clock`, московская дата, ошибки API через
  `ApiProblems`, версии в каталоге. `version.properties`/`CHANGELOG.md` не тронуты. Все 5 minor ревью плана учтены.
- Оценка заявленных отклонений:
  - `planSync(stored, List<LegalDocumentDefinition>)` — **принято**: `InvalidDefinition(index, …)` и повтор id действительно
    определяются только до разбора; функция осталась чистой, сырой тип живёт в domain без Spring. Нужна синхронизация
    architecture.md (см. minor 4).
  - `LegalDocumentError.NotFound(id: String)` — **принято**: синтаксически неверный id тоже `NotFound`, value class для него
    построить нельзя; наружу id не отдаётся.
  - Триггер `BEFORE TRUNCATE` и `CHECK` формата id — **принято**: закрывают реальную дыру строчного триггера и согласованы
    с форматом колонки в architecture.md; оверинжиниринга нет.
  - Проверка текущих версий через доменную `currentOf` по `findAll()` — **принято**: один запрос при старте, результат тот же,
    логика «текущей» версии в одном месте (domain), SQL-аналог (`findCurrent`) покрыт интеграционным тестом.
  - `ON CONFLICT DO NOTHING` без цели — **принято** как обоснованное отступление (прямо задано планом, прокомментировано
    в коде; прочие ограничения — `CHECK`, `NOT NULL` — по-прежнему дают исключение). Замечание к сообщению в логе — minor 1.
  - `@DateTimeFormat(iso = DATE)` для `effective-from` — **принято**: безвредно, делает формат явным.
  - `@ConfigurationPropertiesScan` — **принято**.
- Техдолг T01 (`MissingDatabaseSettingsFailureAnalyzer`): условие стало узким в главном — анализ требует **одновременно**
  сбоя DataSource/подключения **и** неразрешённой `DB_*`; посторонние сбои старта (тест с `legalDocumentStartupSync`)
  больше не подменяются; `runCatching` заменён точным `catch`; фикстура приведена к реальной цепочке. Остаточная ширина
  `SQLException` — minor 2.
- Замечания:
  - [minor] `src/main/kotlin/com/autostatistic/legal/application/LegalDocumentSynchronizer.kt:33-35` — при `insertIfAbsent == false`
    пишется INFO «was published concurrently by another instance», но из-за `ON CONFLICT` без цели `false` означает и занятую
    соседом пару `(type, effective_from)` **другой** версией — тогда сообщение ложное, а версия оператора молча не опубликована
    (последовательно это был бы `DuplicateEffectiveDate`, ERROR). → Писать WARN с нейтральным текстом: «Legal document version
    '<id>' not inserted: id or (type, effective-from) already taken (concurrent start?)»; либо после `false` перечитать
    `findById(id)` и при отсутствии/несовпадении логировать ERROR как `DuplicateEffectiveDate`.
  - [minor] `src/main/kotlin/com/autostatistic/shared/infrastructure/MissingDatabaseSettingsFailureAnalyzer.kt:61` — любой
    `SQLException` в цепочке: если не задан только `DB_PASSWORD`, а сервер пускает без пароля (trust/peer), посторонняя ошибка SQL
    при старте (сбой миграции Flyway, ошибка синхронизации документов) будет подменена сообщением «не задан DB_PASSWORD».
    Сценарий узкий, поэтому не major. → Ограничить SQLState классами подключения/аутентификации:
    `it is SQLException && (it.sqlState?.startsWith("08") == true || it.sqlState?.startsWith("28") == true)` (PostgreSQL:
    `08001` — нет соединения, `28P01` — неверный пароль) и добавить тест «SQLException с SQLState `42601` не анализируется».
  - [minor] `LegalDocumentQueries` (`src/main/kotlin/com/autostatistic/legal/application/LegalDocumentQueries.kt:26-27`) не имеет
    unit-теста: московская дата в `current()` проверена только у синхронизатора, API-тесты используют даты в прошлом. →
    Добавить `LegalDocumentQueriesTest` с фейковым портом и `Clock.fixed` на 21:30 UTC накануне даты вступления (QA может
    закрыть в рамках тестирования).
  - [minor] → architect: `architecture.md`, «Доменная модель → legal.domain» — сигнатура `planSync(stored, configured: List<LegalDocument>)`
    и `NotFound(id)` расходятся с принятой реализацией (`List<LegalDocumentDefinition>`, `NotFound(id: String)`), не описаны
    триггер `BEFORE TRUNCATE` и `CHECK` формата id. → Обновить architecture.md при следующем касании фичи (T04 опирается на
    `LegalDocumentQueries`, контракт которого не менялся, — не блокирует).

<!-- ============ qa-engineer ============ -->
## Тестирование
| Кейс | Проверяет AC | Тип (auto/manual) | Результат |
|------|--------------|-------------------|-----------|
| `current` без входа: оба типа, все поля, `stub = true`, текст-заглушка (`LegalDocumentApiTest`) | AC-1, AC-5 | auto | PASSED |
| Версия по id: JSON целиком (`type`, `versionId`, `effectiveFrom` ISO, точный текст файла, `stub`), `Content-Type: application/json` (**QA**) | AC-1 | auto | PASSED |
| Первый запуск на пустой БД — публикуются умолчания (`LegalDocumentVersioningTest`) | AC-1 | auto | PASSED |
| Оператор добавил `privacy-policy-2` и перезапустил: текущая — новая, прежняя доступна по id с тем же текстом (`LegalDocumentVersioningTest`) | AC-2 | auto | PASSED |
| Версия с будущей датой публикуется, но не становится текущей, доступна по id (**QA**, `LegalDocumentVersioningTest`) | AC-2 | auto | PASSED |
| Московская дата в `current()`: 21:00:00 UTC накануне — уже новая версия; 20:59:59 UTC — ещё прежняя; 23:59:59 МСК дня вступления — новая (**QA**, `LegalDocumentQueriesTest`) | AC-2 | auto | PASSED |
| `current()` без действующей версии — `IllegalStateException` (инвариант старта) (**QA**, `LegalDocumentQueriesTest`) | AC-2 | auto | PASSED |
| Синхронизатор: публикация с `Instant` из `Clock`, московская дата, нет текущей версии ⇒ старт падает (`LegalDocumentSynchronizerTest`) | AC-2 | auto | PASSED |
| `planSync`: вставка, пропуск совпадающих, insert-only, разные типы на одну дату (`PlanSyncTest`) | AC-2 | auto | PASSED |
| Изменение текста опубликованной версии с тем же id: текст в БД прежний, ERROR с id в логе, приложение отвечает (`LegalDocumentVersioningTest`) | AC-3 | auto | PASSED |
| Изменение опубликованной версии — уровень ERROR, имя версии и поле (`[stub]`); совпадающая конфигурация — без ERROR и без вставок (**QA**, `LegalDocumentSynchronizerTest`) | AC-3 | auto | PASSED |
| Новый id на занятую дату того же типа: ERROR, версия не опубликована (unit + интеграционно, `404` по её id) (**QA**) | AC-3 | auto | PASSED |
| `planSync`: изменение каждого поля, повтор id, неверный id, пустой текст (`PlanSyncTest`) | AC-3 | auto | PASSED |
| Неизменяемость в БД: прямые `UPDATE`/`DELETE`/`TRUNCATE` отклоняются триггером (`JdbcLegalDocumentRepositoryTest`) | AC-3 | auto | PASSED |
| Нечитаемый `text-location` ⇒ старт падает, сообщение с id и путём (`LegalDocumentVersioningTest`) | AC-3 | auto | PASSED |
| Гонка двух экземпляров: вставка проиграна (`insertIfAbsent = false`) — старт не падает, в логе есть id версии оператора (**QA**, `LegalDocumentSynchronizerTest`) | AC-2, AC-3 | auto | PASSED |
| Два экземпляра стартуют одновременно на пустой БД с одним набором версий: оба запущены, каждая версия ровно один раз (**QA**, `LegalDocumentConcurrentStartupTest`) | AC-2 | auto | PASSED |
| `404 legal-document-not-found`, ProblemDetail целиком с `instance`: несуществующий id, неверный формат (`LegalDocumentApiTest`) | AC-4 | auto | PASSED |
| `404`: существующий id в другом регистре, id с суффиксом `.md`, id 65 символов, корректный id максимальной длины 64 (**QA**) | AC-4 | auto | PASSED |
| `byId`: неверный формат ⇒ `NotFound(raw)` без обращения к хранилищу (`../etc/passwd`, пробел, регистр, 65 символов); неизвестный ⇒ `NotFound` (**QA**, `LegalDocumentQueriesTest`) | AC-4 | auto | PASSED |
| Формат id: допустимые/недопустимые, граница 64/65 (`LegalDocumentVersionIdTest`) | AC-4 | auto | PASSED |
| Версия по id без входа (`LegalDocumentApiTest`) | AC-5 | auto | PASSED |
| `current` с произвольным `Authorization: Bearer …` — `200`, оба документа (**QA**) | AC-5 | auto | PASSED |

Итого: 23 кейса, все auto (ручных 0: HTTP проверен на реальном сервере — `RANDOM_PORT`/`AppRunner` с настоящим PostgreSQL).
`gradlew.bat clean build` — зелёный, 101 тест PASSED (было 79; QA добавил 22), ktlint и detekt чисты.

Добавленные QA тесты: `legal/application/LegalDocumentQueriesTest` (новый, закрывает minor 3 ревью кода),
`legal/LegalDocumentConcurrentStartupTest` (новый, собственный контейнер), дополнения в `LegalDocumentSynchronizerTest`
(уровень ERROR, гонка вставки), `LegalDocumentApiTest` (AC-4 граничные id, AC-5 с `Authorization`, AC-1 JSON целиком),
`LegalDocumentVersioningTest` (будущая версия, занятая дата); ресурс `src/test/resources/legal-versioning/future-and-duplicate.yaml`.

Разбор minor-замечаний ревью кода:
1. Ложный INFO «published concurrently» при `insertIfAbsent = false` — **не дефект по AC**. Сценарий возможен только при
   одновременном старте экземпляров с **разными** конфигурациями, претендующими на одну пару `(type, effective-from)`
   (ошибка оператора в гонке). Последовательные запуски (AC-2/AC-3) разбирает `planSync` с ERROR; при следующем
   перезапуске проигравшая версия будет отклонена с ERROR `DuplicateEffectiveDate`/`ChangedPublishedVersion`, данные
   и текущие версии корректны (проверено `LegalDocumentSynchronizerTest` «keeps starting when … slot» и
   `LegalDocumentConcurrentStartupTest`). Остаётся неточным текст/уровень лога — техдолг (WARN с нейтральным текстом, как
   предложил tech-lead); тест на гонку проверяет только наличие id в логе, поэтому исправление его не сломает.
2. `MissingDatabaseSettingsFailureAnalyzer` и любой `SQLException` — подтверждено чтением кода (`isDataSourceFailure`
   не смотрит SQLState): при незаданном только `DB_PASSWORD` и сервере с trust/peer посторонний сбой SQL при старте будет
   описан как «не задан DB_PASSWORD». К AC T02 не относится (техдолг T01), сценарий узкий; сообщение при этом не ложное
   (переменная действительно не задана), но скрывает исходную причину. Рекомендация — сузить по SQLState `08*`/`28*`
   (как в ревью) отдельной правкой; падающий тест не оставлен, т.к. это не критерий приёмки задачи.
3. Нет unit-теста московской даты в `current()` — **закрыто**: `LegalDocumentQueriesTest` (граница суток Москва/UTC
   с точностью до секунды).

- Вердикт: **DONE** — AC-1…AC-5 подтверждены автотестами, сборка зелёная.
- Найденные дефекты (шаги, ожидаемо, фактически): дефектов по критериям приёмки нет. Замечания вне AC (техдолг, low):
  - [low] Лог при проигранной вставке: шаги — два экземпляра одновременно стартуют с конфигурациями, где у одной и той же
    даты политики разные id; ожидаемо — WARN/ERROR «версия '<id>' не опубликована: id или (type, effective-from) заняты»;
    фактически — INFO «was published concurrently by another instance» (версия оператора не опубликована).
  - [low] `MissingDatabaseSettingsFailureAnalyzer`: шаги — `DB_URL`/`DB_USERNAME` заданы, `DB_PASSWORD` нет, сервер
    пускает без пароля, при старте падает миграция Flyway (`SQLException`, SQLState `42601`); ожидаемо — исходная ошибка
    миграции; фактически — отчёт «Не заданы параметры подключения к БД: DB_PASSWORD».

## Журнал
| Дата | Агент | Изменение статуса | Комментарий |
|------|-------|-------------------|-------------|
| 2026-10-24 | product-manager | — → DRAFT | Задача создана при декомпозиции MVP (PRD, раздел 12) |
| 2026-11-08 | architect | DRAFT → PLAN_REVIEW | Технический план: legal_document_version (V002, неизменяемость триггером), синхронизация из app.legal.documents при старте (insert-only), публичный API, Arrow (ADR-0008) |
| 2026-11-08 | tech-lead | PLAN_REVIEW → READY | Ревью плана: READY, 5 minor (оценка → M, конфликты внутри конфигурации, нечитаемый text-location, instance) |
| 2026-11-08 | kotlin-backend-developer | READY → IN_PROGRESS | Ветка F-002/T02 от main (1.0.5, T01 слита) |
| 2026-11-08 | kotlin-backend-developer | IN_PROGRESS → IN_REVIEW | V002 + триггер неизменяемости, синхронизация app.legal.documents при старте, публичный API, Arrow/ApiProblems/Clock; 5 minor ревью плана учтены; техдолг T01 по MissingDatabaseSettingsFailureAnalyzer; `gradlew.bat clean build` зелёный (79/79) |
| 2026-11-08 | tech-lead | IN_REVIEW → IN_TESTING | Ревью кода: `gradlew.bat clean build` зелёный (79/79), AC-1…AC-5 покрыты; 7 отклонений от плана приняты; техдолг T01 принят; 0 blocker, 0 major, 4 minor (лог при конфликте вставки, SQLState в анализаторе, тест LegalDocumentQueries, синхронизация architecture.md) |
| 2026-11-08 | qa-engineer | IN_TESTING → DONE | 23 кейса (auto), +22 теста (LegalDocumentQueriesTest — московская дата, LegalDocumentConcurrentStartupTest, ERROR-уровень и гонка вставки, граничные id AC-4, Authorization AC-5, будущая версия и занятая дата); `gradlew.bat clean build` зелёный (101/101); дефектов по AC нет, 2 замечания low вне AC (лог при гонке, SQLState в анализаторе) |
