# F-002/T01: Постоянное хранение данных и тестовое окружение

| Поле        | Значение                         |
|-------------|----------------------------------|
| Статус      | DONE                             |
| Фича        | [F-002](./feature.md)            |
| Тип         | tech                             |
| Зависит от  | F-001 (все задачи)               |
| Оценка      | M                                |
| Круг правок | 1                                |

<!-- ============ product-manager ============ -->
## Описание
Первая фича с данными. Приложению нужно постоянное хранилище, которое переживает перезапуски (PRD NFR-3), а тестам —
воспроизводимое окружение с хранилищем того же типа, что и в эксплуатации. Хранилище и способ доступа к нему выбирает
architect, по умолчанию в стеке — PostgreSQL. При развёртывании хранилище размещается в РФ (FR-PD-1): это требование
к эксплуатации, в задаче оно только фиксируется в документации.

## Критерии приёмки
- [x] AC-1: Given пустое хранилище и настроенное подключение, When приложение запускается, Then структура данных
  создаётся автоматически, без ручных скриптов. При повторном запуске она не пересоздаётся и данные не теряются.
- [x] AC-2: Given запущенное приложение, When запрошена проверка работоспособности, Then в ответе видно, что хранилище
  доступно. Given хранилище недоступно, When запрошена проверка, Then статус «не работает».
- [x] AC-3: Given хранилище недоступно при старте, When приложение запускается, Then старт завершается понятной ошибкой
  без зависания и без вывода пароля подключения.
- [x] AC-4: Given репозиторий, When просмотрены файлы конфигурации, Then параметры подключения (адрес, пользователь,
  пароль) задаются через окружение, а пароли эксплуатационного хранилища в репозитории отсутствуют.
- [x] AC-5: Given чистый клон и окружение, описанное в документации, When выполнен `./gradlew build`, Then
  интеграционные тесты работают с хранилищем того же типа, что и в эксплуатации, без ручного создания схемы.
  Данные одного теста не влияют на другой.
- [x] AC-6: Given документация проекта, When разработчик читает её, Then в ней описаны локальный запуск с хранилищем,
  требования к окружению для тестов и требование размещать эксплуатационное хранилище в РФ.

## Открытые вопросы
- (нет)

<!-- ============ architect ============ -->
## Технический план
Решение — [ADR-0007](../../architecture/adr/ADR-0007-postgresql-flyway-jdbcclient.md), [architecture.md](./architecture.md)
(разделы «Модель данных», «Конфигурация», «Тестирование»). Кода приложения (бинов) задача не добавляет — только
зависимости, конфигурацию, миграцию, тестовую инфраструктуру и документацию.

- **Зависимости** (`gradle/libs.versions.toml`, все без версий — BOM Boot 4.1.2):
  - `implementation`: `org.springframework.boot:spring-boot-starter-jdbc`, `org.springframework.boot:spring-boot-starter-flyway`,
    `org.flywaydb:flyway-database-postgresql`; `runtimeOnly`: `org.postgresql:postgresql`;
  - `testImplementation`: `org.springframework.boot:spring-boot-testcontainers`, `org.testcontainers:testcontainers-postgresql`.
  - `build.gradle.kts`: в `tasks.test { … }` добавить `systemProperty("spring.profiles.active", "test")`.
- **Конфигурация:**
  - `src/main/resources/application.yaml` — добавить:
    ```yaml
    spring.datasource:
      url: ${DB_URL}
      username: ${DB_USERNAME}
      password: ${DB_PASSWORD}
      hikari:
        connection-timeout: 5s
        data-source-properties.connectTimeout: 5
    management.endpoint.health:
      show-components: always
      show-details: never
    ```
    Умолчаний для `DB_*` нет; Flyway — настройки по умолчанию (`classpath:db/migration`).
  - `src/main/resources/application-local.yaml` — `spring.datasource.url: jdbc:postgresql://localhost:5432/auto_statistic`,
    `username/password: auto_statistic` (только для локальной БД из `compose.yaml`; не эксплуатационный пароль).
  - `src/test/resources/application-test.yaml` — `spring.datasource.url: jdbc:tc:postgresql:18-alpine:///auto_statistic?TC_DAEMON=true`,
    `username: test`, `password: test`.
  - `compose.yaml` (корень): сервис `postgres`, образ `postgres:18-alpine`, `POSTGRES_DB/USER/PASSWORD = auto_statistic`,
    порт `5432:5432`, именованный том, смонтированный в `/var/lib/postgresql` (в образах 18+ каталог данных изменился —
    не `/var/lib/postgresql/data`), `healthcheck` на `pg_isready`.
- **Модель данных / миграции:** `src/main/resources/db/migration/V001__baseline.sql` — комментарий-заголовок
  («baseline: схема управляется Flyway, см. ADR-0007») и `SELECT 1;`. Таблиц не создаёт (первые таблицы — T02, T04).
- **Доменные типы и ошибки:** нет.
- **API-контракт:** `GET /actuator/health` — `200 {"status":"UP","components":{"db":{"status":"UP"},…}}`, у компонентов
  только `status` (нет `details`); при недоступной БД — `503`, `status: "DOWN"`, `components.db.status: "DOWN"`.
- **Тестовая инфраструктура** (`src/test/kotlin/com/autostatistic/support/`, используется всеми следующими задачами):
  - `PostgresContainers.newContainer(): PostgreSQLContainer` (`org.testcontainers.postgresql.PostgreSQLContainer`, `postgres:18-alpine`);
  - `DedicatedPostgresConfiguration` — `@TestConfiguration(proxyBeanMethods = false)`, `@Bean @ServiceConnection` контейнер
    (для `@SpringBootTest`, которым нужен свой контейнер);
  - `AppRunner.run(container, vararg args): ConfigurableApplicationContext` — `SpringApplication.run(AutoStatisticApplication, …)`
    с `--spring.profiles.active=test`, `--server.port=0` и `--spring.datasource.{url,username,password}` контейнера;
  - `LogCapture` — подключает Logback `ListAppender<ILoggingEvent>` к корневому логгеру на время блока, отдаёт
    отформатированные сообщения + текст исключений;
  - `TestData.uniqueEmail()`.
- **Тесты** (Kotest `FunSpec`, пакет `com.autostatistic.shared.infrastructure` — техническая инфраструктура БД):
  - `DatabaseMigrationTest` (AC-1): на собственном контейнере `AppRunner` запускает приложение → в `flyway_schema_history`
    есть запись `script = 'V001__baseline.sql'`, `success = true`; тест создаёт таблицу-пробу и строку; закрывает контекст, запускает снова →
    число строк истории и `installed_on` V001 не изменились, строка-проба на месте.
  - `DatabaseHealthTest` (AC-2, общий контейнер): `components.db.status == "UP"`, в теле нет ключа `details` ни на одном уровне.
  - `DatabaseHealthDownTest` (AC-2): `@SpringBootTest(RANDOM_PORT)` + `@Import(DedicatedPostgresConfiguration)` +
    `@DirtiesContext`; остановить контейнер → `GET /actuator/health` = `503`, `status: DOWN`, `components.db.status: DOWN`;
    ответ приходит быстрее 15 с (Hikari `connection-timeout` 5 s).
  - `DatabaseUnavailableStartupTest` (AC-3): `SpringApplication.run` с профилем `test`, `--spring.datasource.url=jdbc:postgresql://127.0.0.1:<свободный закрытый порт>/x`,
    `--spring.datasource.password=<уникальный маркер>`; старт бросает исключение за < 30 с (Kotest `timeout`), в цепочке есть
    `java.net.ConnectException` или `SQLException`/`FlywayException`; маркер пароля отсутствует и в сообщениях цепочки,
    и в `LogCapture`.
  - `DatasourceConfigurationTest` (AC-4): загрузить `classpath:application.yaml` через `YamlPropertySourceLoader` →
    `spring.datasource.url/username/password` равны `${DB_URL}`/`${DB_USERNAME}`/`${DB_PASSWORD}`.
  - Изменить `AutoStatisticApplicationTest`: тест «context loads without database» заменить на «context loads with
    DataSource and Flyway migrations applied» (`DataSource` и `Flyway` бины есть, `flyway.info().applied()` не пуст).
  - AC-5 обеспечивается всеми тестами выше в `./gradlew build`; правило изоляции данных — в README (уникальные данные,
    собственный контейнер для глобальных изменений).
- **Документация** (AC-6): новый `README.md` в корне — требования (JDK 17, Docker для `./gradlew build`), локальный запуск
  (`docker compose up -d`, `./gradlew bootRun --args='--spring.profiles.active=local'`), переменные окружения `DB_URL`,
  `DB_USERNAME`, `DB_PASSWORD`, требование размещать эксплуатационную БД, её резервные копии и логи с ПДн в РФ (FR-PD-1),
  ссылка на ADR-0007. `docs/architecture/overview.md` уже обновлён архитектором.
- **Риски:** без Docker сборка красная (документировать); Windows + Docker Desktop — Testcontainers находит Docker
  автоматически, при проблемах — `DOCKER_HOST`/`TESTCONTAINERS_*` в README; `PortInUseTest`/`ServerPortOverrideTest`
  теперь тоже поднимают БД (через профиль `test`) — проверить, что они зелёные; старт тестов медленнее (контейнер один на JVM).

<!-- ============ tech-lead ============ -->
## Ревью плана
- Вердикт: **READY**
- Декомпозиция и AC: технический срез без бизнес-логики, размер M адекватен; закладывает инфраструктуру (`support/*`), на которую
  опираются T02–T07. AC проверяемы, у каждого есть конкретный тест; план согласован с ADR-0007 и conventions.
- Замечания (не блокируют, учесть при реализации):
  - [minor] Профиль `test` включается только системным свойством в `tasks.test`: запуск спецификации из IDE без Gradle
    (Kotest-плагин) не найдёт `DB_URL`. → В README в разделе про тесты указать «запускать через Gradle» (или настройку
    `spring.profiles.active=test` для IDE).
  - [minor] `DatabaseHealthDownTest` останавливает контейнер-бин, которым управляет Spring: убедиться, что закрытие контекста
    после `@DirtiesContext` не падает на повторном `stop()` (у Testcontainers он идемпотентен — достаточно не глушить ошибку).
  - [minor] `DatabaseUnavailableStartupTest`: свободный закрытый порт получать как в `PortInUseTest` (`ServerSocket(0)` →
    закрыть → использовать номер), а не константой.
- Синхронизация `conventions.md` с ADR-0007…0012 выполнена тимлидом (разделы «Функциональный стиль», «Spring»,
  «База данных», «Тесты», чек-лист) — правила обязательны с этой задачи.

<!-- ============ kotlin-backend-developer ============ -->
## Реализация
- **Изменённые файлы:**
  - сборка: `gradle/libs.versions.toml` (6 библиотек без версий — BOM Boot), `build.gradle.kts` (зависимости,
    `systemProperty("spring.profiles.active", "test")` в `tasks.test`);
  - конфигурация: `src/main/resources/application.yaml`, `src/main/resources/application-local.yaml` (новый),
    `src/test/resources/application-test.yaml` (новый), `compose.yaml` (новый);
  - миграция: `src/main/resources/db/migration/V001__baseline.sql`;
  - тестовая инфраструктура `src/test/kotlin/com/autostatistic/support/`: `PostgresContainers.kt`,
    `DedicatedPostgresConfiguration.kt`, `AppRunner.kt`, `LogCapture.kt`, `TestData.kt`;
  - тесты `src/test/kotlin/com/autostatistic/shared/infrastructure/`: `DatabaseMigrationTest.kt`, `DatabaseHealthTest.kt`,
    `DatabaseHealthDownTest.kt`, `DatabaseUnavailableStartupTest.kt`, `DatasourceConfigurationTest.kt`;
  - изменены тесты F-001: `AutoStatisticApplicationTest.kt`, `HealthEndpointTest.kt`;
  - документация: `README.md` (новый), статус фичи в `feature.md` и `docs/features/README.md`.
- **Что сделано:**
  - PostgreSQL 18 + Flyway + `spring-boot-starter-jdbc` (ADR-0007); подключение только из `DB_URL`/`DB_USERNAME`/`DB_PASSWORD`
    без умолчаний; Hikari `connection-timeout` 5 с и драйверный `connectTimeout` 5 с; health — компоненты со статусами без
    деталей (`show-components: always`, `show-details: never`).
  - `V001__baseline.sql` — комментарий + `SELECT 1;`, таблиц не создаёт.
  - Профиль `local` (БД из `compose.yaml`: `postgres:18-alpine`, том в `/var/lib/postgresql`, healthcheck `pg_isready`);
    профиль `test` — общий контейнер `jdbc:tc:postgresql:18-alpine:///auto_statistic?TC_DAEMON=true`.
  - `support/*` по плану. `LogCapture.capture { … }` возвращает `Captured(result: Result<T>, lines)`: исход блока
    (в т.ч. исключение) и строки логов (сообщение + текст исключения со стеком).
  - README: требования (JDK 17, Docker для `build`), локальный запуск, переменные окружения, размещение БД/копий/логов с ПДн
    в РФ (FR-PD-1), правила изоляции тестовых данных, ссылка на ADR-0007.
  - Учтены minor ревью плана: (1) README — «запускать тесты через Gradle» либо `-Dspring.profiles.active=test` для IDE;
    (2) `DatabaseHealthDownTest` останавливает контейнер-бин, повторный `stop()` при закрытии контекста идемпотентен, ошибки
    не глушатся (прогон зелёный, ошибок закрытия нет); (3) `DatabaseUnavailableStartupTest` берёт закрытый порт через
    `ServerSocket(0)` → закрыть → номер.
- **Тесты** (`gradlew.bat clean build`, Docker Desktop 27.2.0 запущен; 15 тестов, 0 упавших, ktlint + detekt зелёные, ~1 мин 20 с):
  - AC-1 `DatabaseMigrationTest` — собственный контейнер, два запуска `AppRunner`: V001 `success = true`; после перезапуска
    число строк истории и `installed_on` V001 не изменились, строка-проба на месте.
  - AC-2 `DatabaseHealthTest` (общий контейнер) — `200`, `components.db.status = UP`, ключа `details` нет ни на одном уровне;
    `DatabaseHealthDownTest` (собственный контейнер, `@DirtiesContext`) — после остановки БД `503`, `DOWN`, `db = DOWN`, < 15 с.
  - AC-3 `DatabaseUnavailableStartupTest` — старт падает за < 30 с (Kotest `timeout` + замер), в цепочке
    `ConnectException`/`SQLException`/`FlywayException`, маркер пароля нет ни в сообщениях цепочки, ни в логах (логи не пусты —
    защита от «пустого» перехвата). Отдельный прогон спецификации в свежей JVM — зелёный (~8,5 с).
  - AC-4 `DatasourceConfigurationTest` — в `application.yaml` `spring.datasource.url/username/password` = `${DB_*}`.
  - AC-5 — все тесты выше работают с PostgreSQL 18 в контейнере без ручной схемы; изоляция описана в README.
  - AC-6 — `README.md` (проверяется ревью).
  - F-001: `AutoStatisticApplicationTest` — «context loads with DataSource and Flyway migrations applied»;
    `PortInUseTest`, `ServerPortOverrideTest` — зелёные (поднимают БД через профиль `test`).
  - Запуск: `./gradlew build` (Windows: `gradlew.bat build`), нужен запущенный Docker.
- **Отклонения от плана:**
  - `spring.datasource.hikari.connection-timeout: 5000` (мс) вместо `5s`: `HikariConfig.connectionTimeout` — `long`,
    строка с единицей не связывается (`NumberFormatException: "5s"`, контекст не стартует). Значение то же — 5 с.
  - `HealthEndpointTest` (F-001), тест «health endpoint does not expose component details» проверял **отсутствие**
    `components`, что противоречит контракту T01 (`show-components: always`). Заменён на «health endpoint exposes component
    statuses without details»: `details` нет, у каждого компонента только ключ `status`.
  - `LogCapture` перед подключением аппендера вызывает `LoggingSystem.beforeInitialize()/initialize()` Spring Boot (если
    логирование уже инициализировано — вызовы ничего не делают). Без этого первая инициализация логирования внутри
    `SpringApplication.run` сбрасывает Logback (`LoggerContext.reset()`) и отцепляет аппендер — перехват был бы пустым,
    а проверка «пароля нет в логах» — ложнозелёной.


### Круг правок 1 (замечания QA)
- **D-1 [major] — исправлено.** `src/main/resources/application.yaml`: `spring.datasource.hikari.data-source-properties.loginTimeout: 5`.
  - Причина: Hikari при инициализации пула вызывает `DriverDataSource.setLoginTimeout(max(1, (500 + connectionTimeout)/1000))` →
    `DriverManager.setLoginTimeout(5)`, но pgjdbc 42.7.14 (`Driver.timeout`) берёт `loginTimeout` из свойств, где его умолчание
    `"0"`, и до `DriverManager.getLoginTimeout()` не доходит — таймаута на установление соединения нет. `connectTimeout` ограничивает
    только TCP-connect, `connection-timeout` Hikari не может прервать поток, заблокированный в драйвере.
  - `loginTimeout` ограничивает всё установление соединения (TCP, SSL-согласование, аутентификация): драйвер выполняет его в
    рабочем потоке и ждёт не дольше таймаута, затем бросает `PSQLException` «Connection attempt timed out». Значение 5 с — как
    у `connectTimeout` и `connection-timeout`; старт на «зависшем» сервере падает за ~7 с.
  - `socketTimeout` **не задан** сознательно: это таймаут любого чтения из сокета на всё время жизни соединения — он оборвал бы
    длинные запросы (миграции Flyway, будущие отчёты/выгрузки) и привёл бы к ложным сбоям под нагрузкой. Защиту от зависших
    запросов при необходимости даёт `statement_timeout`/`queryTimeout` на уровне конкретных операций (решение — за architect,
    когда появятся такие запросы). Ограничение: при истечении `loginTimeout` рабочий поток драйвера может оставаться
    заблокированным в чтении, пока сервер не закроет соединение (daemon-поток, на старт и ответ health не влияет).
  - `DatabaseStartupFailureTest` («…accepts connections but never responds fails without hanging») — зелёный; дополнительно проверяю,
    что в цепочке исключения есть `SQLException`/`FlywayException` (ошибка подключения, а не посторонний сбой).
- **З-1 [minor] — учтено.** `shared/infrastructure/MissingDatabaseSettingsFailureAnalyzer` (Boot `FailureAnalyzer`, регистрация в
  `src/main/resources/META-INF/spring.factories`, не бин): если `spring.datasource.url/username/password` не заданы или остались
  плейсхолдерами `${DB_*}`, при ошибке старта выводится «Не заданы параметры подключения к БД: переменные окружения DB_URL, …» и
  действие (задать `DB_*` или профиль `local`). Выводятся только имена переменных, значения — нет. Тесты:
  `MissingDatabaseSettingsFailureAnalyzerTest` (4 unit) и проверка лога в QA-тесте «startup without connection parameters…».
- **З-2 [minor] — учтено.** README, «Локальный запуск»: как распознать занятый порт `5432` и обойти (остановить службу или порт `5433`
  в compose + `--spring.datasource.url`). В «Конфигурации эксплуатации» описаны `connectTimeout`/`loginTimeout`.
- Прогон: `gradlew.bat clean build` (Docker Desktop 27.2.0) — **26 тестов, 0 упавших**, ktlint + detekt зелёные, ~1 мин 10 с.
- Отклонение от плана (круг 1): план не добавлял кода приложения — `MissingDatabaseSettingsFailureAnalyzer` добавлен по З-1
  (диагностика старта, не бизнес-логика, вне слоёв домена; при несогласии ревью — удаляется без влияния на AC).

<!-- ============ tech-lead ============ -->
## Ревью кода
- Вердикт: **IN_TESTING** (0 blocker, 0 major, 3 minor)
- Проверено: ветка `F-002/T01` (1 коммит от `main`), `gradlew.bat clean build` — зелёный (15/15 тестов, ktlint, detekt; Docker
  запущен). Все изменения задачи закоммичены, `version.properties` / `CHANGELOG.md` не тронуты. AC-1…AC-6 реализованы и покрыты
  тестами по плану; кода приложения нет, слои не затронуты; секретов эксплуатации в репозитории нет (`local` / `test` —
  только учётки для локальной/тестовой БД, как в плане); стиль спецификаций (FunSpec, конструкторные бины,
  `@ApplyExtension`, `returnResult` + Kotest-матчеры, given/when/then) соответствует conventions. Учтены 3 minor ревью плана.
- Оценка отклонений от плана — **все три приняты**:
  - `hikari.connection-timeout: 5000` вместо `5s` — обосновано: `spring.datasource.hikari.*` связывается напрямую с сеттерами
    `HikariDataSource` (`setConnectionTimeout(long)`), конвертация `Duration` там не работает. Значение то же (5 с), в YAML есть
    комментарий о единицах. Ошибка плана, не реализации.
  - `HealthEndpointTest` (F-001): старая проверка «нет `components`» прямо противоречит контракту T01 (`show-components: always`),
    утверждённому в architecture.md. Замена сохраняет исходный смысл F-001 (детали не раскрываются) и усиливает его: у каждого
    компонента ровно ключ `status`. Корректно.
  - Предынициализация логирования в `LogCapture` — нужна по существу: без неё первый `SpringApplication.run` в свежей JVM делает
    `LoggerContext.reset()` и отцепляет аппендер, проверка AC-3 «пароля нет в логах» стала бы ложнозелёной. Защита от этого
    закреплена проверкой `captured.lines.shouldNotBeEmpty()`. `beforeInitialize()/initialize()` у Logback идемпотентны при уже
    инициализированной системе, подавляющий turbo-фильтр снимается в `initialize`. Принято (см. minor 3 про документирование).
- Замечания (`[blocker]` / `[major]` / `[minor]`, файл:строка):
  - [minor] `src/test/kotlin/com/autostatistic/support/LogCapture.kt:41` — `appender.list.toList()` читается без синхронизации,
    а `ListAppender` пишет в `ArrayList` из других потоков (Hikari housekeeper; в T04–T07 — потоки Tomcat при HTTP-тестах).
    Возможен `ConcurrentModificationException` / потеря событий — флаки в задачах, которые будут опираться на `LogCapture`.
    → Копировать под монитором аппендера (`AppenderBase.doAppend` синхронизирован на нём): `synchronized(appender) { appender.list.toList() }`.
  - [minor] `src/test/kotlin/com/autostatistic/HealthEndpointTest.kt:69` — `forEach` по компонентам проходит вхолостую, если
    `components` пустой объект. → Перед циклом добавить `.shouldNotBeEmpty()` (или проверить наличие хотя бы `ping`).
  - [minor] `src/test/kotlin/com/autostatistic/support/LogCapture.kt:60` — в свежей JVM предынициализация выполняется с пустым
    `StandardEnvironment`, и последующий `SpringApplication.run` внутри блока уже не переинициализирует логирование: `logging.*`
    из `application*.yaml` (паттерны, конфиг-файл) в перехвате не применятся (уровни применяются). Сейчас не влияет — таких
    настроек нет. → Указать это ограничение в KDoc `ensureSpringLoggingInitialized`, чтобы при появлении `logging.config` /
    маскирующих паттернов в T04+ не получить расхождение между тестом и эксплуатацией.
- Minor-замечания не блокируют; их можно учесть попутно в T02/T04 (первые потребители `LogCapture`).

### Ревью кода — круг правок 1
- Вердикт: **IN_TESTING** (0 blocker, 0 major, 3 minor)
- Проверено: `git log/diff d0a1da8..099dd1d` (QA `ecb550f` + разработчик `099dd1d`) и итоговый `git diff main...F-002/T01`;
  рабочее дерево чистое, всё закоммичено; `version.properties` / `CHANGELOG.md` не тронуты. `gradlew.bat clean build`
  (Docker 27.2.0) — **зелёный: 26/26 тестов**, ktlint + detekt зелёные; тест D-1 «…accepts connections but never responds…» — 6,7 с.
- **D-1 — исправление принято.** `hikari.data-source-properties.loginTimeout: 5` — правильный рычаг: pgjdbc берёт `loginTimeout`
  из свойств (умолчание `"0"`) и не доходит до `DriverManager.getLoginTimeout()`, поэтому таймаут, который выставляет Hikari, не
  действовал; `loginTimeout` ограничивает всё установление соединения (TCP + SSL + аутентификация). Отказ от `socketTimeout`
  обоснован и согласуется с ADR-0007: глобальный таймаут чтения оборвал бы длинные миграции/отчёты; защита от зависших запросов —
  `statement_timeout`/`queryTimeout` по месту, решение за architect при появлении таких запросов. Комментарий в YAML и README
  объясняют причину — регрессия при «уборке» конфигурации маловероятна; тест QA проверяет и время, и тип ошибки (`SQLException`/`FlywayException`).
- **З-1 — отклонение от плана (код приложения) принято.** `MissingDatabaseSettingsFailureAnalyzer` — диагностика старта, не бин и не
  бизнес-логика, лежит в `shared/infrastructure`, регистрация через `META-INF/spring.factories` — штатный механизм Boot; значения
  свойств в отчёт не попадают (покрыто unit-тестом с маркером), срабатывает только при неразрешённых `${DB_*}` (в профилях
  `local`/`test` молчит), интеграционно проверен QA-тестом без `DB_*`. Объём мал, на AC и архитектуру не влияет.
- **З-2 — принято.** README: диагностика занятого `5432` (`netstat`/`lsof`), два обхода, оговорка «не коммитить» правку compose;
  раздел эксплуатации описывает `connectTimeout`/`loginTimeout`/`connection-timeout` и сообщение без `DB_*`.
- **Тесты QA** (`DatabaseStartupFailureTest`, `ProductionDatasourceConfigurationTest`, `TestDatabaseEnvironmentTest`) и правки
  minor прошлого круга (`synchronized(appender)`, KDoc `ensureSpringLoggingInitialized`, `components.shouldNotBeEmpty()`) —
  корректны: собственные контейнеры/порты для глобальных сценариев, общий контейнер не трогается, given/when/then, Kotest-матчеры.
- Замечания:
  - [minor] `src/main/kotlin/com/autostatistic/shared/infrastructure/MissingDatabaseSettingsFailureAnalyzer.kt:21,26` — анализатор с
    `HIGHEST_PRECEDENCE` подменяет отчёт о **любой** ошибке старта, если `DB_*` не заданы: посторонний сбой, случившийся раньше
    создания `DataSource` (например, ошибка привязки другого свойства), будет показан как «не заданы DB_*» — исходная причина
    уйдёт в debug. Сейчас приемлемо (без `DB_*` старт всё равно упадёт на `DataSource`). → При случае сузить срабатывание:
    анализировать, только если в цепочке `failure` есть исключение создания бина `dataSource` / `DataSourceProperties`.
  - [minor] `MissingDatabaseSettingsFailureAnalyzer.kt:30` — `runCatching` перехватывает любой `Throwable`, включая `Error`.
    → Ловить конкретно `IllegalArgumentException` (так `PropertySourcesPropertyResolver` сообщает о неразрешимом плейсхолдере).
  - [minor] `MissingDatabaseSettingsFailureAnalyzer.kt:42` — `missingDatabaseVariables` публичен только ради unit-теста.
    → Сделать `internal`.
- Minor не блокируют; можно учесть попутно (T02+), не требует нового круга.

<!-- ============ qa-engineer ============ -->
## Тестирование
Прогон: `gradlew.bat clean build` (Docker Desktop 27.2.0) — 22 теста, 21 зелёный, **1 красный — воспроизводит дефект D-1**;
`ktlintCheck`, `detekt` — зелёные. Тесты QA помечены «QA» в колонке «Тип».

| Кейс | Проверяет AC | Тип (auto/manual) | Результат |
|------|--------------|-------------------|-----------|
| Пустая БД: первый старт применяет V001 (`success = true`); повторный старт — история и `installed_on` не изменились, строка-проба на месте (`DatabaseMigrationTest`) | AC-1 | auto | pass |
| Ручная: jar с профилем `local` на чистом `postgres:18-alpine` → «Successfully applied 1 migration»; создана таблица-проба; перезапуск БД и приложения → «Schema is up to date», `installed_on` и строка-проба на месте | AC-1 | manual | pass |
| Health при доступной БД: `200`, `db = UP`, ключа `details` нет ни на одном уровне (`DatabaseHealthTest`) | AC-2 | auto | pass |
| У каждого компонента health ровно ключ `status`, список компонентов не пуст (`HealthEndpointTest`, усилен QA по minor ревью) | AC-2 | auto | pass |
| БД остановлена во время работы: `503`, `status = DOWN`, `db = DOWN`, ответ < 15 с (`DatabaseHealthDownTest`) | AC-2 | auto | pass |
| Ручная: `docker stop` БД → `curl /actuator/health` = `503`, `db: DOWN` за 5 с; БД снова запущена → `200`, `UP` | AC-2 | manual | pass |
| Старт на закрытом порту: ошибка подключения < 30 с, маркера пароля нет в цепочке исключений и логах (`DatabaseUnavailableStartupTest`) | AC-3 | auto | pass |
| Старт с неверным паролем на доступной БД: «password authentication failed», маркера пароля нет в цепочке и логах (`DatabaseStartupFailureTest`) | AC-3 | auto (QA) | pass |
| **Старт на «зависшем» сервере БД (TCP принимает, протокол не отвечает): старт должен завершиться ошибкой ≤ 20 с** (`DatabaseStartupFailureTest` / «startup against a database host that accepts connections but never responds fails without hanging») | AC-3 | auto (QA) | **fail — D-1** |
| Старт без профиля и без `DB_*`: падает сразу (< 20 с) на конфигурации DataSource, к «умолчаниям» не подключается (`DatabaseStartupFailureTest`) | AC-3, AC-4 | auto (QA) | pass (см. замечание З-1) |
| `application.yaml`: `spring.datasource.url/username/password` = `${DB_URL}`/`${DB_USERNAME}`/`${DB_PASSWORD}` (`DatasourceConfigurationTest`) | AC-4 | auto | pass |
| Приложение без профиля стартует и подключается к БД, заданной только через `DB_URL`/`DB_USERNAME`/`DB_PASSWORD` (`current_user` = заданный) (`ProductionDatasourceConfigurationTest`) | AC-4 | auto (QA) | pass |
| Во всех `application*.yaml` из `src/main/resources` пароль БД — только `${DB_PASSWORD}`, исключение — профиль `local` с `localhost` (`ProductionDatasourceConfigurationTest`) | AC-4 | auto (QA) | pass |
| Тестовая БД — PostgreSQL 18, все миграции применены автоматически (`TestDatabaseEnvironmentTest`) | AC-5 | auto (QA) | pass |
| `compose.yaml`, профиль `test` и `PostgresContainers` используют один образ `postgres:18-alpine` (`TestDatabaseEnvironmentTest`) | AC-5 | auto (QA) | pass |
| Контекст с `DataSource` и применёнными миграциями Flyway (`AutoStatisticApplicationTest`); тесты F-001 (`PortInUseTest`, `ServerPortOverrideTest`) зелёные с БД | AC-5 | auto | pass |
| Изоляция: тесты, меняющие глобальное состояние (остановка БД, перезапуск, неверный пароль, «зависший» сервер), — на собственных контейнерах/портах; общий контейнер не трогают | AC-5 | manual (ревью кода тестов) | pass |
| README: требования (JDK 17, Docker), локальный запуск, `DB_*`, правила изоляции, запуск тестов через Gradle, размещение БД/копий/логов с ПДн в РФ, ссылка на ADR-0007 | AC-6 | manual | pass (см. замечание З-2) |

Исправления тестового кода по minor ревью кода: `LogCapture` — копирование событий под монитором аппендера
(`synchronized(appender)`), KDoc об ограничении предынициализации логирования; `HealthEndpointTest` — `components.shouldNotBeEmpty()`
перед циклом.

- Вердикт: **CHANGES_REQUESTED** (1 major)
- Найденные дефекты (шаги, ожидаемо, фактически):
  - **D-1 [major] AC-3: старт зависает, если сервер БД принимает TCP-соединение, но не отвечает по протоколу**
    (зависший/перегруженный PostgreSQL, балансировщик/прокси/VPN, принимающий соединение).
    - Шаги: (1) открыть на 127.0.0.1 сокет, который принимает соединения и ничего не отвечает (`ServerSocket(0)` без `accept()` —
      соединение принимает ядро); (2) запустить приложение с `--spring.datasource.url=jdbc:postgresql://127.0.0.1:<порт>/x`.
      Автотест: `DatabaseStartupFailureTest` → «startup against a database host that accepts connections but never responds fails
      without hanging» (сейчас красный, `TimeoutException` через 20 с).
    - Ожидаемо: старт завершается понятной ошибкой подключения за ограниченное время (порядка `connection-timeout` 5 с).
    - Фактически: `SpringApplication.run` висит в `ConnectionFactoryImpl.enableSSL` → `PGStream.receiveChar` (чтение без таймаута);
      при замере не завершился и за 400 с. На этой машине то же воспроизвелось с немаршрутизируемым `10.255.255.1:5432`
      (сетевой посредник принимает TCP): «Read timed out» только через 88 с. Hikari `connection-timeout: 5000` и драйверный
      `connectTimeout: 5` ограничивают лишь получение соединения из пула и TCP-connect, но не согласование SSL/аутентификацию.
    - Предложение (проверено QA временным аргументом, затем откачено): добавить драйверный `loginTimeout` —
      `spring.datasource.hikari.data-source-properties.loginTimeout: 5` в `application.yaml`; с ним тест зелёный, старт падает за ~7 с.
      Решение о значении/дополнительном `socketTimeout` — за разработчиком/архитектором.
- Замечания (не дефекты, не блокируют):
  - З-1 [minor] Без `DB_*` (эксплуатационная конфигурация) старт падает с `'url' must start with "jdbc"` в длинной цепочке
    `BeanCreationException`; имя `DB_URL` нигде не упоминается (ни в исключении, ни в логах). Формально AC-3 касается
    недоступной БД, а не отсутствующих параметров, но диагностика неочевидна. Можно учесть попутно (например, валидацией
    `DB_*` при старте с понятным сообщением) или вынести в техдолг.
  - З-2 [minor] README: при локальном запуске порт `5432` может быть занят установленным локально PostgreSQL (на машине QA —
    служба `postgres.exe`): `docker compose up` проходит, но приложение с профилем `local` подключается к чужому серверу и
    падает с «password authentication failed». Стоит добавить подсказку (освободить порт или переопределить
    `--spring.datasource.url`/порт в compose).

### Тестирование — круг правок 1
Прогон: `gradlew.bat clean build` (Docker 27.2.0) — **зелёный: 28/28 тестов**, ktlint + detekt зелёные. Проверено `git diff ecb550f..HEAD`:
`application.yaml` (`loginTimeout: 5`), `MissingDatabaseSettingsFailureAnalyzer` + `META-INF/spring.factories`, README.

| Кейс | Проверяет AC | Тип (auto/manual) | Результат |
|------|--------------|-------------------|-----------|
| **D-1:** старт на «зависшем» сервере БД (TCP принимается, протокол молчит) завершается ошибкой `SQLException`/`FlywayException` за < 15 с (факт ~6,8 с); маркер пароля не попадает ни в цепочку исключений, ни в логи (`DatabaseStartupFailureTest`, тест усилен QA: время старта и отсутствие пароля) | AC-3 | auto (QA) | pass |
| **D-1, ручная:** jar без профиля на «чёрной дыре» `127.0.0.1:<порт>` (сокет без `accept`) → `FlywaySqlUnableToConnectToDbException` ← `PSQLException` «Истекло время ожидания подключения», exit 1 за 13 с вместе со стартом JVM; пароль в выводе отсутствует | AC-3 | manual | pass |
| Регрессия AC-3: закрытый порт (`DatabaseUnavailableStartupTest`), неверный пароль (`DatabaseStartupFailureTest`) — быстрая понятная ошибка, пароль не раскрыт | AC-3 | auto | pass |
| **З-1:** без `DB_*` — в логе `APPLICATION FAILED TO START` с «Не заданы параметры подключения к БД: … DB_URL, DB_USERNAME, DB_PASSWORD», < 20 с (`DatabaseStartupFailureTest`) | AC-3, AC-4 | auto | pass |
| **З-1:** задан только URL и пользователь — в описании диагностики только `DB_PASSWORD` (`DatabaseStartupFailureTest` / «startup with only the password variable missing…») | AC-3, AC-4 | auto (QA) | pass |
| **З-1:** при заданных `DB_*`/профиле `test` анализатор молчит и не подменяет причину (неверный пароль — в логе нет «Не заданы параметры…») (`DatabaseStartupFailureTest`) | AC-3 | auto (QA) | pass |
| Анализатор (unit): все/часть переменных не заданы, значения (пароль) не попадают в отчёт, отсутствующие свойства, все заданы литералами, **плейсхолдеры `${DB_*}` разрешаются из заданных переменных → анализа нет** (`MissingDatabaseSettingsFailureAnalyzerTest`, последний кейс — QA) | AC-3, AC-4 | auto | pass |
| **З-1, ручная:** jar без профиля и без `DB_*` → `APPLICATION FAILED TO START`, Description со списком `DB_URL, DB_USERNAME, DB_PASSWORD`, Action с подсказкой | AC-3, AC-4 | manual | pass |
| **З-2:** README — блок «Порт 5432 занят?»: симптом, диагностика `netstat`/`lsof`, два обхода; раздел эксплуатации описывает `connectTimeout`/`loginTimeout`/`connection-timeout` и сообщение без `DB_*` | AC-6 | manual | pass |
| Регрессия AC-1 (`DatabaseMigrationTest`), AC-2 (`DatabaseHealthTest`, `HealthEndpointTest`, `DatabaseHealthDownTest`), AC-4 (`DatasourceConfigurationTest`, `ProductionDatasourceConfigurationTest`), AC-5 (`TestDatabaseEnvironmentTest`, `AutoStatisticApplicationTest`, тесты F-001) | AC-1, AC-2, AC-4, AC-5 | auto | pass |

Добавлено QA в круге 1: `DatabaseStartupFailureTest` — «зависший» сервер: замер времени и отсутствие маркера пароля
в исключениях/логах; неверный пароль: анализатор не подменяет причину; новый тест «startup with only the password variable
missing names just DB_PASSWORD in the diagnostics»; `MissingDatabaseSettingsFailureAnalyzerTest` — разрешение плейсхолдеров
из заданных переменных. Production-код не менялся.

- Вердикт: **DONE** — D-1 исправлен, З-1 и З-2 учтены, AC-1…AC-6 подтверждены, дефектов нет.
- Замечания (не дефекты): minor ревью кода круга 1 по анализатору (широкий охват при `HIGHEST_PRECEDENCE`, `runCatching`,
  видимость `missingDatabaseVariables`) QA подтверждает как техдолг; поведение покрыто тестами, учесть попутно в T02+.

## Журнал
| Дата | Агент | Изменение статуса | Комментарий |
|------|-------|-------------------|-------------|
| 2026-10-24 | product-manager | — → DRAFT | Задача создана при декомпозиции MVP (PRD, раздел 12) |
| 2026-11-08 | architect | DRAFT → PLAN_REVIEW | Технический план: PostgreSQL 18 + Flyway + JdbcClient + Testcontainers (ADR-0007), V001, профили local/test, compose.yaml, тестовая инфраструктура support/*, README |
| 2026-11-08 | tech-lead | PLAN_REVIEW → READY | Ревью плана: READY, 3 minor; conventions.md синхронизирован с ADR-0007…0012 |
| 2026-11-08 | kotlin-backend-developer | READY → IN_PROGRESS | Ветка F-002/T01 от main (5e7aa0d) |
| 2026-11-08 | kotlin-backend-developer | IN_PROGRESS → IN_REVIEW | PostgreSQL/Flyway/JDBC, V001, профили local/test, compose.yaml, support/*, 5 новых спецификаций, README; 3 minor ревью плана учтены; `gradlew.bat clean build` зелёный (15/15); 3 отклонения описаны в «Реализации» |
| 2026-11-08 | tech-lead | IN_REVIEW → IN_TESTING | Ревью кода: `gradlew.bat clean build` зелёный (15/15); AC-1…AC-6 реализованы; 3 отклонения от плана приняты; 0 blocker, 0 major, 3 minor (`LogCapture` — синхронизация чтения и KDoc, `HealthEndpointTest` — пустые `components`) |
| 2026-11-08 | qa-engineer | IN_TESTING → CHANGES_REQUESTED | 18 кейсов (14 auto, 4 manual), +7 автотестов QA (`DatabaseStartupFailureTest`, `ProductionDatasourceConfigurationTest`, `TestDatabaseEnvironmentTest`); minor ревью в тестовом коде исправлены; `gradlew.bat clean build`: 21/22, красный тест воспроизводит D-1 [major] — старт зависает на сервере БД, принимающем TCP без ответа (нет `loginTimeout`); 2 minor-замечания (З-1, З-2) |
| 2026-11-08 | kotlin-backend-developer | CHANGES_REQUESTED → IN_REVIEW | Круг 1: D-1 — драйверный `loginTimeout: 5` (умолчание pgjdbc 0 перекрывало login timeout Hikari), `socketTimeout` не задан (обрывал бы длинные запросы); З-1 — `MissingDatabaseSettingsFailureAnalyzer` с именами незаданных `DB_*`; З-2 — README про занятый порт 5432; `gradlew.bat clean build` зелёный (26/26) |
| 2026-11-08 | tech-lead | IN_REVIEW → IN_TESTING | Ревью кода, круг 1: `gradlew.bat clean build` зелёный (26/26); D-1 (`loginTimeout: 5`, без `socketTimeout`) принято; отклонение `MissingDatabaseSettingsFailureAnalyzer` + `spring.factories` (З-1) принято; README (З-2) и тесты QA — ок; 0 blocker, 0 major, 3 minor (анализатор: широкий охват при `HIGHEST_PRECEDENCE`, `runCatching`, видимость `missingDatabaseVariables`) |
| 2026-11-08 | qa-engineer | IN_TESTING → DONE | Круг 1: D-1 подтверждён исправленным (старт на «зависшем» сервере падает за ~6,8 с, пароль не раскрыт), З-1/З-2 учтены; 10 кейсов (7 auto, 3 manual), +1 новый и 3 усиленных автотеста QA; `gradlew.bat clean build` зелёный (28/28); дефектов нет |
