# F-002/T03: Отправка писем: конфигурация и dev-заглушка

| Поле        | Значение                         |
|-------------|----------------------------------|
| Статус      | DONE                             |
| Фича        | [F-002](./feature.md)            |
| Тип         | tech                             |
| Зависит от  | F-002/T02                        |
| Оценка      | S                                |
| Круг правок | 1                                |

<!-- ============ product-manager ============ -->
## Описание
Регистрации и безопасности аккаунта нужны письма: подтверждение, уведомления, восстановление пароля. Домен
и адрес отправителя пока неизвестны (PRD O1, отложено пользователем), почтовый сервис выбирает architect (QA4).
Поэтому задача даёт общий механизм отправки с параметрами из конфигурации и заглушку, которая в разработке и тестах
перехватывает письма. Содержание конкретных писем описано в задачах, где они появляются.

Ссылки в письмах ведут на веб-интерфейс, это отдельный проект (PRD Q2). Базовый адрес веб-интерфейса задаётся
конфигурацией (Допущение).

## Критерии приёмки
- [x] AC-1: Given конфигурация, When просмотрены её параметры, Then адрес и имя отправителя, базовый адрес
  веб-интерфейса для ссылок и параметры почтового сервиса задаются через окружение. Секреты почтового сервиса
  в репозитории отсутствуют.
- [x] AC-2: Given включён режим заглушки (по умолчанию в локальной разработке и тестах), When приложение отправляет
  письмо, Then письмо не уходит наружу, а сохраняется в заглушке: получатель, тема, текст. Тесты могут прочитать
  последнее письмо для адреса.
- [x] AC-3: Given режим заглушки, When письмо отправлено, Then в лог пишется только факт отправки (получатель, тип
  письма), без содержимого и без ссылок с токенами (NFR-SEC-3).
- [x] AC-4: Given почтовый сервис недоступен, When приложение отправляет письмо, Then ошибка записывается в лог,
  а пользовательская операция, вызвавшая письмо, не падает с внутренней ошибкой (Допущение). Пользователь может
  запросить письмо повторно там, где это предусмотрено.
- [x] AC-5: Given эксплуатационный режим без настроенного адреса отправителя или адреса веб-интерфейса, When
  приложение запускается, Then старт завершается понятной ошибкой конфигурации. Молча отправлять письма с пустыми
  параметрами нельзя.
- [x] AC-6: Given любое письмо, When оно сформировано, Then оно на русском языке, а ссылки в нём построены
  от настроенного адреса веб-интерфейса.

## Открытые вопросы
- (нет) Домен и отправитель — PRD O1, отложено пользователем. Почтовый сервис с обработкой данных в РФ — PRD O2 / QA4.

<!-- ============ architect ============ -->
## Технический план
Решение — [ADR-0011](../../architecture/adr/ADR-0011-email-smtp-stub.md), [architecture.md](./architecture.md) («Конфигурация»).
Почтовый сервис — любой SMTP-провайдер (выбор провайдера с обработкой в РФ, PRD O2, — параметры окружения, не код).
Конкретные письма (тексты) — в T04/T05; здесь только механизм.

- **Зависимости:** `org.springframework.boot:spring-boot-starter-mail` (без версии, BOM). Arrow уже есть (T02).
- **Модули / пакеты:**
  - `shared.domain.EmailAddress` — smart-конструктор по architecture.md («shared.domain»): нужен здесь как тип получателя,
    переиспользуется T04/T05 (unit-тест `EmailAddressTest`: trim + lowercase, 254/255 символов, форматы).
  - `mail.application`:
    - `EmailKind` (`@JvmInline value class EmailKind(val code: String)`), `EmailMessage(to: EmailAddress, kind: EmailKind, subject: String, body: String)`,
      `data object EmailDeliveryFailed`;
    - `fun interface EmailSender { fun send(message: EmailMessage): Either<EmailDeliveryFailed, Unit> }`.
  - `shared.infrastructure`:
    - `WebProperties` — `@ConfigurationProperties("app.web") data class(val baseUrl: URI?)`, в `init`: `requireNotNull(baseUrl)
      { "app.web.base-url (APP_WEB_BASE_URL) must be set: base URL of the web interface for links in emails" }` и
      `require(scheme in http/https && isAbsolute)`; обязателен во всех режимах (в `local`/`test` задан в профиле);
    - `WebLinks(webProperties)` — `fun link(path: String, query: Map<String, String> = emptyMap()): String` через
      `UriComponentsBuilder.fromUri(baseUrl).path(path)…encode()`; учитывает базовый URL с путём и без завершающего `/`.
  - `mail.infrastructure`:
    - `MailProperties` — `@ConfigurationProperties("app.mail") data class(val mode: MailMode = SMTP, val fromAddress: String?, val fromName: String = "auto-statistic")`,
      `enum MailMode { STUB, SMTP }`; в `init` при `SMTP`: `fromAddress` задан и проходит `EmailAddress.parse`, иначе
      `IllegalArgumentException("app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email when app.mail.mode=smtp")`;
    - `MailConfiguration` — `@EnableConfigurationProperties(MailProperties, WebProperties)`; бин `EmailSender`:
      `@ConditionalOnProperty("app.mail.mode", havingValue = "stub")` ⇒ `StubEmailSender`;
      `havingValue = "smtp", matchIfMissing = true` ⇒ `SmtpEmailSender(mailSender.getIfAvailable() ?: error("app.mail.mode=smtp requires spring.mail.host (SPRING_MAIL_HOST)"), props)`
      (параметр `ObjectProvider<JavaMailSender>`);
    - `StubEmailSender : EmailSender, CapturedEmails` — `ConcurrentHashMap<EmailAddress, CopyOnWriteArrayList<EmailMessage>>`
      (изменяемое состояние — с комментарием-причиной «dev/test stub», ADR-0011); `CapturedEmails { fun lastFor(to: EmailAddress): EmailMessage?; fun allFor(to: EmailAddress): List<EmailMessage> }`;
      лог INFO `Email captured by stub: kind={}, to={}`;
    - `SmtpEmailSender` — `MimeMessageHelper(message, false, "UTF-8")`, `setFrom(InternetAddress(fromAddress, fromName, "UTF-8"))`,
      `setText(body, false)`; `catch (e: MailException)` ⇒ лог ERROR `Email delivery failed: kind={}, to={}, error={}` с
      `e.javaClass.simpleName` (без `e.message` и без стека с содержимым) ⇒ `EmailDeliveryFailed.left()`. Отдельная функция
      `buildMimeMessage(...)` для теста кодировки.
- **Конфигурация** (`application.yaml`):
  ```yaml
  app:
    mail:
      mode: smtp
      from-name: auto-statistic
    # app.mail.from-address и app.web.base-url — без умолчаний (APP_MAIL_FROM_ADDRESS, APP_WEB_BASE_URL)
  spring.mail:
    default-encoding: UTF-8
    properties:
      mail.smtp.connectiontimeout: 5000
      mail.smtp.timeout: 5000
      mail.smtp.writetimeout: 5000
      mail.smtp.starttls.enable: true
  management.health.mail.enabled: false
  ```
  `application-local.yaml` и `application-test.yaml`: `app.mail.mode: stub`, `app.web.base-url: http://localhost:3000`.
  Хост/порт/логин/пароль SMTP — только окружение `SPRING_MAIL_HOST`, `SPRING_MAIL_PORT`, `SPRING_MAIL_USERNAME`,
  `SPRING_MAIL_PASSWORD`. README: таблица переменных + необязательный Mailpit для локальной проверки в режиме `smtp`.
- **API-контракт / модель данных:** нет.
- **Доменные типы и ошибки:** `EmailAddress` + `EmailAddressError { Blank; TooLong; InvalidFormat }`; `EmailDeliveryFailed`.
- **Тесты:**
  - `StubEmailSenderTest` (unit, AC-2/AC-3): `lastFor`/`allFor`; лог содержит kind и адрес, **не** содержит тему, тело и
    маркер-«токен» из тела (`LogCapture`).
  - `SmtpEmailSenderTest` (unit, AC-4/AC-6): `JavaMailSenderImpl` на `127.0.0.1:<закрытый порт>` с таймаутами 1 с ⇒ `Left`,
    без исключения наружу, ERROR в логе без тела; `buildMimeMessage` ⇒ `Content-Type` содержит `charset=UTF-8`, `From`
    с именем, тема/тело на кириллице читаются без искажений.
  - `MailConfigurationTest` (AC-5, `ApplicationContextRunner` с `MailConfiguration` + `MailSenderAutoConfiguration`):
    `smtp` без `from-address` ⇒ контекст не стартует, сообщение причины содержит `app.mail.from-address`; без `base-url` ⇒
    `app.web.base-url`; без `spring.mail.host` ⇒ `spring.mail.host`; `stub` ⇒ бин `StubEmailSender`; всё задано ⇒ `SmtpEmailSender`.
  - `WebLinksTest` (AC-6): базовый URL со слешем/без, с путём, query кодируется (`+`, `=`, кириллица).
  - `MailConfigurationSecretsTest` (AC-1): основной `application.yaml` не содержит `spring.mail.password`/`username`/`host`.
- **Риски:** `WebProperties` обязателен во всех режимах — все тестовые контексты получают значение из профиля `test`
  (проверить `PortInUseTest`, `ServerPortOverrideTest`, `ApplicationContextRunner`-тесты); detekt `TooGenericExceptionCaught`
  не срабатывает — ловится только `MailException`.

<!-- ============ tech-lead ============ -->
## Ревью плана
- Вердикт: **READY**
- Декомпозиция и AC: механизм отправки без конкретных писем — разумная граница; AC-1…AC-6 покрыты тестами, проверка
  конфигурации при старте и запрет логирования содержимого соответствуют ADR-0011. Зависимость от T02 (Arrow) обоснована.
- Замечания (не блокируют, учесть при реализации):
  - [minor] Имя `MailProperties` совпадает с классом Spring Boot (`…mail.autoconfigure.MailProperties`) — путаница в импортах
    и в `MailConfigurationTest`, где подключается `MailSenderAutoConfiguration`. → Назвать `AppMailProperties`.
  - [minor] `WebProperties`/`WebLinks` — общий код (`shared`), а включаются через `@EnableConfigurationProperties` в
    `mail.infrastructure.MailConfiguration`. → Вынести в `shared.infrastructure` (например, `WebConfiguration`), чтобы `account`
    в T04 не зависел от конфигурации `mail`.
  - [minor] `buildMimeMessage` выполняется вне `catch (MailException)`: `MessagingException`/`UnsupportedEncodingException` из
    `MimeMessageHelper`/`InternetAddress` вылетят наружу исключением. → Собирать сообщение внутри `MimeMessagePreparator`
    (Spring обернёт в `MailPreparationException`, подкласс `MailException`) или ловить и эти исключения точечно.
  - [minor] `StubEmailSenderTest`/`SmtpEmailSenderTest` помечены как unit, но используют `LogCapture` (корневой логгер) —
    допустимо; следить, чтобы они не шли параллельно с другими спецификациями, пишущими в тот же логгер.

<!-- ============ kotlin-backend-developer ============ -->
## Реализация
- **Изменённые файлы:**
  - сборка: `gradle/libs.versions.toml` (`spring-boot-starter-mail`, без версии), `build.gradle.kts`;
  - main: `shared/domain/EmailAddress.kt`; `shared/infrastructure/WebProperties.kt`, `WebLinks.kt`, `WebConfiguration.kt`;
    `mail/application/EmailSender.kt` (`EmailKind`, `EmailMessage`, `EmailDeliveryFailed`, `EmailSender`);
    `mail/infrastructure/AppMailProperties.kt` (+ `MailMode`), `MailConfiguration.kt`, `StubEmailSender.kt` (+ `CapturedEmails`),
    `SmtpEmailSender.kt`; `application.yaml`, `application-local.yaml`;
  - техдолг T02: `legal/application/LegalDocumentSynchronizer.kt`, `shared/infrastructure/MissingDatabaseSettingsFailureAnalyzer.kt`;
  - test: `shared/domain/EmailAddressTest.kt`, `shared/infrastructure/WebLinksTest.kt`, `mail/MailStubProfileTest.kt`,
    `mail/infrastructure/{StubEmailSenderTest, SmtpEmailSenderTest, MailConfigurationTest, MailConfigurationSecretsTest}.kt`,
    `support/ProductionMailSettings.kt` (новые); `support/AppRunner.kt`, `legal/LegalDocumentConcurrentStartupTest.kt`,
    `legal/application/LegalDocumentSynchronizerTest.kt`, `shared/infrastructure/{MissingDatabaseSettingsFailureAnalyzerTest,
    DatabaseStartupFailureTest, ProductionDatasourceConfigurationTest}.kt`, `src/test/resources/application-test.yaml`;
  - `README.md` (раздел «Письма и ссылки на веб-интерфейс»: таблица переменных, Mailpit).
- **Что сделано:**
  - `EmailAddress.parse` — trim → `Blank`; > 254 → `TooLong`; формат по architecture.md (локальная часть ≤ 64, домен ≥ 2 метки
    1–63 без `-` по краям, только ASCII) → `InvalidFormat`; результат в нижнем регистре; `toString()` = адрес.
  - Порт `EmailSender` → `Either<EmailDeliveryFailed, Unit>`; `EmailMessage.toString()` без темы и тела (там ссылки с токенами).
  - `AppMailProperties` (`app.mail.mode` = `smtp` по умолчанию / `stub`, `from-address`, `from-name`): при `smtp` невалидный
    или пустой `from-address` → старт падает с `app.mail.from-address (APP_MAIL_FROM_ADDRESS) must be a valid email when app.mail.mode=smtp`.
  - `WebProperties` (`app.web.base-url`, обязателен во всех режимах, абсолютный `http(s)` с хостом) и `WebLinks.link(path, query)` —
    в `shared.infrastructure`, подключаются `WebConfiguration`; `MailConfiguration` от них не зависит (minor 2 ревью плана).
  - `MailConfiguration`: `stub` ⇒ `StubEmailSender` (бин типа `StubEmailSender`, поэтому доступен и как `EmailSender`, и как
    `CapturedEmails`); `smtp`/не задано ⇒ `SmtpEmailSender`, без `JavaMailSender` (нет `spring.mail.host`) — `app.mail.mode=smtp requires spring.mail.host (SPRING_MAIL_HOST)`.
  - `StubEmailSender`: `ConcurrentHashMap<EmailAddress, CopyOnWriteArrayList>` с комментарием-причиной; лог INFO
    `Email captured by stub: kind=…, to=…`.
  - `SmtpEmailSender`: письмо собирается в `MimeMessagePreparator` (`MimeMessageHelper` UTF-8, `From` с именем, `text/plain`),
    поэтому `MessagingException`/`UnsupportedEncodingException` приходят как `MailException` (minor 3 ревью плана); `catch (MailException)` ⇒
    ERROR `Email delivery failed: kind=…, to=…, error=<SimpleName>` без `message`/стека ⇒ `Left`. `buildMimeMessage` (internal) —
    тот же код сборки для теста кодировки.
  - Конфигурация по плану: `spring.mail.default-encoding`, таймауты 5 с, STARTTLS, `management.health.mail.enabled: false`;
    SMTP-хост/логин/пароль только из окружения; профили `local`/`test` — `stub` и `base-url: http://localhost:3000`.
  - **Замечание T02 (1), low:** `LegalDocumentSynchronizer` при `insertIfAbsent == false` пишет WARN
    `Legal document version '<id>' not inserted: id or (type, effective-from) already taken (concurrent start?)` вместо ложного INFO
    «published concurrently»; тест гонки проверяет уровень WARN, текст и отсутствие старого сообщения.
  - **Замечание T02 (2), low:** `MissingDatabaseSettingsFailureAnalyzer` учитывает `SQLException` только с SQLState классов
    `08*` (нет соединения) и `28*` (аутентификация); тесты: `08001`, `28P01` анализируются, `42601` (сбой миграции при незаданном
    только `DB_PASSWORD`) и `SQLException` без SQLState — нет.
- **Тесты:** `gradlew.bat clean build` (нужен Docker) — зелёный: 169 тестов PASSED (было 101, +68), ktlint и detekt чисты.
  - `EmailAddressTest` — нормализация, 254/255 символов, пробельный ввод, допустимые/недопустимые форматы (локальная часть 64/65, метка 63/64);
  - `StubEmailSenderTest` (AC-2/AC-3) — `lastFor`/`allFor`, разные получатели, поиск по нормализованному адресу; лог содержит
    kind и адрес и не содержит темы, ссылки и маркера-токена (`LogCapture`); `EmailMessage.toString()` без содержимого;
  - `SmtpEmailSenderTest` (AC-4/AC-6) — закрытый порт, таймауты 1 с ⇒ `Left(EmailDeliveryFailed)` без исключения, ERROR без
    токена и темы; `Content-Type` `text/plain; charset=UTF-8`, `From` с адресом и кириллическим именем, тема/тело на кириллице
    после сериализации читаются без искажений (`=?UTF-8?`);
  - `MailConfigurationTest` (AC-5, `ApplicationContextRunner` + `MailSenderAutoConfiguration`) — без/с невалидным `from-address`,
    без `base-url`, относительный/`ftp`/`mailto` `base-url`, без `spring.mail.host` ⇒ старт падает с именем параметра; всё задано ⇒
    `SmtpEmailSender`; `stub` ⇒ `StubEmailSender` = `CapturedEmails`, `base-url` обязателен и в `stub`;
  - `WebLinksTest` (AC-6) — базовый URL со слешем/без, с путём, путь без ведущего `/`, строгое кодирование query (`+`, `=`, `&`,
    пробел, `/`, кириллица), проверки `WebProperties`;
  - `MailConfigurationSecretsTest` (AC-1) — в `application*.yaml` из main нет `spring.mail.host/username/password`, в основном нет
    `from-address`/`base-url`; таймауты и выключенный mail health;
  - `MailStubProfileTest` (AC-2/AC-6, `@SpringBootTest`, профиль `test`) — приложение использует заглушку, `JavaMailSender` нет,
    письмо читается через `CapturedEmails.lastFor`, ссылка от `http://localhost:3000`.
  - Запуск: `gradlew.bat build` или выборочно `gradlew.bat test --tests "com.autostatistic.mail.*"`.
- **Отклонения от плана:**
  - `MailProperties` → `AppMailProperties`; `WebProperties`/`WebLinks` включаются `shared.infrastructure.WebConfiguration`, а не
    `MailConfiguration` (minor 1–2 ревью плана). Сборка письма — в `MimeMessagePreparator` (minor 3).
  - `WebProperties` хранит проверенный адрес в `validatedBaseUrl: URI` (не-null), чтобы `WebLinks` не разыменовывал nullable;
    `baseUrl: URI?` остаётся параметром привязки. `AppMailProperties.sender: EmailAddress?` — разобранный адрес для `SmtpEmailSender`
    (конструктор `SmtpEmailSender(mailSender, from: EmailAddress, fromName)` вместо всего `props`).
  - `WebLinks`: значения query передаются как URI-переменные (`queryParam(name, "{pN}")` + `encode().buildAndExpand`), т.к.
    `encode()` без переменных оставляет `+`/`=`/`&` в значениях как есть.
  - `EmailMessage.toString()` переопределён (без темы/тела) — защита от случайного логирования ссылок с токенами.
  - Тесты эксплуатационного профиля T01 (`DatabaseStartupFailureTest`, `ProductionDatasourceConfigurationTest`) получают
    `support/ProductionMailSettings.args` (`base-url`, `from-address`, `spring.mail.host`) — иначе старт падал бы на новых
    обязательных параметрах, а не на проверяемой БД (риск, отмеченный в плане).
  - `LegalDocumentConcurrentStartupTest` (QA T02) стабильно падал в полной сборке ветки (и воспроизводился на `main` при запуске
    поднабора спецификаций): два одновременных `SpringApplication.run` в одной JVM гоняются за общий Logback при
    переинициализации логирования (`Unable to find Spring Environment in logger context`) — гонка теста, не кода приложения.
    Добавлен `AppRunner.runConcurrently` (без `LoggingApplicationListener`), тест переведён на него; проверяемый сценарий
    (гонка миграций и публикации версий) не изменился. *(Круг 1: заменено запуском в отдельных JVM-процессах, см. ниже.)*
- **Круг правок 1 (ревью кода):**
  - **[major] `LegalDocumentConcurrentStartupTest` нестабилен** — выбран надёжный вариант: оба экземпляра запускаются
    **отдельными JVM-процессами** (`support/SeparateJvmApp.kt` + точка входа `support/SeparateJvmAppMain.kt`), а не двумя
    `SpringApplication.run` в одной JVM. Обоснование: исключение `LogbackMetricsAutoConfiguration` закрыло бы только вторую
    из найденных гонок за статическое состояние JVM (Logback `LoggerContext`; дальше могли бы всплыть другие — JMX,
    `URL.setURLStreamHandlerFactory` Tomcat и т. п.), и каждый раз тест ослаблялся бы отключением частей приложения.
    Отдельные процессы — как в эксплуатации — делят только БД, приложение стартует полностью, без исключений
    автоконфигураций и слушателей. Механика: процесс берёт JDK и classpath тестов (`java.home`, `java.class.path`;
    classpath через `@argfile` — лимит командной строки Windows), аргументы те же, что у `AppRunner.run` (профиль `test`,
    БД контейнера, `v2.yaml`). Каждый процесс печатает маркер готовности и ждёт строку в stdin; тест дожидается готовности
    обоих и даёт сигнал одновременно — Spring стартует синхронно (в пробном прогоне оба процесса прошли валидацию Flyway
    с разницей 6 мс, один применил миграции под блокировкой Flyway, второй их увидел). Проверки прежние: оба экземпляра
    стартовали (код выхода 0 + маркер `STARTED`, при ошибке — хвост вывода процесса в сообщении), каждая версия опубликована
    ровно один раз (запрос к БД контейнера через `JdbcClient`). `AppRunner.runConcurrently` (без `LoggingApplicationListener`)
    удалён; `AppRunner.arguments` стал публичным для переиспользования.
    **Стабильность:** 10 изолированных прогонов подряд
    `gradlew.bat test --tests "com.autostatistic.legal.LegalDocumentConcurrentStartupTest" --rerun` — 10/10 зелёных
    на итоговом коде, 14–21 с на прогон; серия на промежуточной версии (до дочитывания вывода процесса после выхода) — тоже 10/10.
    Ограничение (как и у прежнего варианта в одной JVM): точное перекрытие вставок версий не гарантируется — в пробном прогоне
    второй экземпляр уже застал опубликованные версии; ветка проигранной вставки детерминированно покрыта
    `LegalDocumentSynchronizerTest`.
  - [minor] `MailConfigurationSecretsTest` — конфигурации читаются из `src/main/resources` (файлы `application*.yaml`), а не
    отбором classpath по `"/main/"`: не зависит от output-каталога Gradle/IDE (рабочий каталог тестов — корень проекта).
  - [minor] `SmtpEmailSenderTest` — `parsed.content.shouldBeInstanceOf<String>()` вместо `as String`.
  - [minor] `WebLinks` — в KDoc: `path` — литерал из кода без `{`/`}` (попадает в шаблон URI), данные пользователя и токены —
    только через `query`. Передачу пути URI-переменной не делал: пути — константы кода, KDoc достаточно (вариант ревьюера).
  - Файлы круга 1: `support/SeparateJvmApp.kt`, `support/SeparateJvmAppMain.kt` (новые); `support/AppRunner.kt`,
    `legal/LegalDocumentConcurrentStartupTest.kt`, `mail/infrastructure/{MailConfigurationSecretsTest, SmtpEmailSenderTest}.kt`,
    `shared/infrastructure/WebLinks.kt` (KDoc).
  - `gradlew.bat clean build` (Docker) — зелёный: 169 тестов PASSED, 0 failed; ktlint и detekt чисты.

<!-- ============ tech-lead ============ -->
## Ревью кода
- Вердикт: **CHANGES_REQUESTED** (0 blocker, 1 major, 3 minor)
- Проверено: `git diff main...F-002/T03` (1 коммит `a33866d`, всё по задаче закоммичено, `version.properties`/`CHANGELOG.md`
  не тронуты); `gradlew.bat clean build` — зелёный, 169/169, ktlint и detekt чисты. Дополнительно: изолированный запуск
  `gradlew.bat test --tests "com.autostatistic.legal.LegalDocumentConcurrentStartupTest"` — 4 прогона, 1 красный (см. major).
- AC-1…AC-6 реализованы и покрыты тестами; слои соблюдены (`shared.domain.EmailAddress` без Spring, порт в `mail.application`,
  реализации и конфигурация в `infrastructure`), `!!` нет, изменяемое состояние только в заглушке с причиной, ловится только
  `MailException`, в логах нет темы/тела/`e.message`. Минорные замечания ревью плана учтены.
- Заявленные отклонения — **приняты**:
  - `WebProperties.validatedBaseUrl` (не-null) при `baseUrl: URI?` для привязки — убирает разыменование nullable в `WebLinks`;
  - `AppMailProperties.sender: EmailAddress?` и `SmtpEmailSender(mailSender, from, fromName)` — адрес разбирается один раз
    smart-конструктором, отправитель не зависит от всего `props`;
  - query через URI-переменные + `encode().buildAndExpand` — правильный способ строгого кодирования (`encode()` на шаблоне
    не трогает `+`/`=`/`&` в значениях); точное ожидаемое значение зафиксировано в `WebLinksTest`;
  - `EmailMessage.toString()` без темы/тела — правильная защита NFR-SEC-3, покрыта тестом;
  - `ProductionMailSettings.args` в тестах эксплуатационного профиля T01 — необходимо, иначе старт падал бы на новых
    обязательных параметрах, а не на проверяемой БД; проверяемые сценарии T01 не изменились.
- Попутные исправления T02 — **приняты**: WARN с нейтральным текстом в `LegalDocumentSynchronizer` (тест проверяет уровень,
  текст и отсутствие старого сообщения); `MissingDatabaseSettingsFailureAnalyzer` по SQLState `08*`/`28*` — корректно
  отсекает сбой миграции (`42601`) и `SQLException` без SQLState, неразрешённые `${DB_*}` по-прежнему ловятся по бину
  `dataSource`; тесты на `08001`/`08006`/`28P01`/`28000`/`42601`/без SQLState есть.
- `AppRunner.runConcurrently` без `LoggingApplicationListener`: проверяемый сценарий **не ослаблен** — слушатель отвечает
  только за инициализацию логирования, гонка Flyway-миграций и публикации версий двумя контекстами на одной пустой БД
  осталась прежней, проверки теста не менялись. Но стабилизация неполная (major ниже).
- Замечания:
  - [major] `src/test/kotlin/com/autostatistic/support/AppRunner.kt:26` — `LegalDocumentConcurrentStartupTest` по-прежнему
    флакает: изолированный запуск упал 1 раз из 4 на другой гонке за общий Logback `LoggerContext` —
    `BeanCreationException: logbackMetrics` ← `ArrayIndexOutOfBoundsException` в `LoggerContext.addListener`
    (`LogbackMetricsAutoConfiguration` из двух контекстов одновременно добавляет слушателя в не-потокобезопасный список).
    Отключение `LoggingApplicationListener` закрывает только одну из гонок за общее для JVM состояние логирования; в полной
    сборке тест прошёл, потому что логирование уже было инициализировано предыдущими спецификациями и тайминги другие.
    → Убрать из одновременного старта всё, что делит статическое состояние Logback: как минимум исключить
    `LogbackMetricsAutoConfiguration` в `runConcurrently` (`--spring.autoconfigure.exclude=…`) и обновить KDoc с причиной;
    надёжнее — запускать второй экземпляр отдельным JVM-процессом. Подтвердить стабильность серией изолированных прогонов
    (не менее 10 подряд, `test --rerun --tests …LegalDocumentConcurrentStartupTest`) и указать результат в «Реализации».
  - [minor] `src/test/kotlin/com/autostatistic/mail/infrastructure/MailConfigurationSecretsTest.kt:16` — отбор main-ресурсов
    по `"/main/"` в URL завязан на раскладку Gradle (`build/resources/main`); в IDE с другим output-каталогом
    `single { … }` упадёт. → Отбирать по отсутствию в `build/resources/test` / сравнением с `classpath:` ресурсами теста
    или читать файлы напрямую из `src/main/resources`.
  - [minor] `src/test/kotlin/com/autostatistic/mail/infrastructure/SmtpEmailSenderTest.kt:104` — `(parsed.content as String)`
    → `parsed.content.shouldBeInstanceOf<String>()` (понятное сообщение вместо `ClassCastException`).
  - [minor] `src/main/kotlin/com/autostatistic/shared/infrastructure/WebLinks.kt:21` — `path` идёт в шаблон URI, поэтому
    `{…}` в пути будут восприняты как переменные (`buildAndExpand` упадёт или подставит значение). Пути — константы кода,
    риск низкий. → Отметить в KDoc «путь — литерал без `{}`» или передавать путь тоже URI-переменной/сегментами.

### Круг 1 (повторное ревью)
- Вердикт: **IN_TESTING** (0 blocker, 0 major, 2 minor)
- Проверено: изменения круга `git diff 6821882 bed0ea2` и итоговый `git diff main...F-002/T03` (всё по задаче закоммичено,
  `version.properties`/`CHANGELOG.md` не тронуты); `gradlew.bat clean build` — зелёный, 169/169, ktlint и detekt чисты.
  Изолированно `gradlew.bat test --rerun --tests "com.autostatistic.legal.LegalDocumentConcurrentStartupTest"` — **10/10 зелёных**;
  после серии зависших дочерних JVM (`SeparateJvmAppMain`) нет.
- [major] круга 0 (флакающий `LegalDocumentConcurrentStartupTest`) — **закрыт**: экземпляры в отдельных JVM-процессах делят
  только БД, гонки за статическое состояние Logback исключены по построению. Сценарий **не ослаблен**: полный контекст
  с Flyway и публикацией версий на одной пустой БД, синхронный старт Spring по сигналу через stdin после загрузки обеих JVM,
  проверяются код выхода 0 + маркер `STARTED` у обоих и ровно по одной записи каждой версии. Утечки при падении/таймауте нет:
  `awaitReady`/`awaitExit` ограничены по времени, `close()` в `finally` делает `destroyForcibly()`, вывод вычитывается
  непрерывно (нет блокировки на заполненном пайпе). Windows: classpath через `@argfile` (лимит 32K), экранирование `\` и `"`
  в кавычках соответствует формату argfile, `bin/java` без `.exe` разрешается `CreateProcess`.
- 3 minor круга 0 — **исправлены** (`src/main/resources` вместо фильтра по `/main/`, `shouldBeInstanceOf<String>()`,
  KDoc `WebLinks` о `path` без `{}`).
- Замечания:
  - [minor] `src/test/kotlin/com/autostatistic/support/SeparateJvmAppMain.kt:19` — `readlnOrNull()` при EOF (тестовая JVM
    умерла/убита до `go()`) возвращает `null`, и дочерний процесс всё равно стартует приложение на БД контейнера.
    Процесс в итоге завершится, но делает лишнюю работу без родителя. → `readlnOrNull() ?: exitProcess(2)`.
  - [minor] `src/test/kotlin/com/autostatistic/legal/LegalDocumentConcurrentStartupTest.kt:27` — `List(2) { launch(...) }`
    вне `try`: если второй `launch` бросит (например, `IOException` при старте процесса), первый процесс не будет закрыт.
    → Собирать экземпляры в изменяемый список внутри `try` (или закрывать уже запущенные при исключении в `launch`).

<!-- ============ qa-engineer ============ -->
## Тестирование
| Кейс | Проверяет AC | Тип (auto/manual) | Результат |
|------|--------------|-------------------|-----------|
| В `application*.yaml` из main нет `spring.mail.host/username/password`; в основном нет `from-address`/`base-url` (`MailConfigurationSecretsTest`) | AC-1 | auto | PASSED |
| Отправитель, имя, базовый URL и SMTP host/port/username/password берутся из переменных окружения с именами из README (`APP_*`, `SPRING_MAIL_*`, relaxed-привязка `SystemEnvironmentPropertySource`) (`MailEnvironmentConfigurationTest`) | AC-1 | auto | PASSED |
| Режим smtp, собранный из `spring.mail.*`/`app.mail.*`, доставляет письмо на настроенный сервер: конверт, `From` с кириллическим именем, ссылка от `base-url` с путём (`SmtpEmailSenderDeliveryTest`, `FakeSmtpServer`) | AC-1, AC-6 | auto | PASSED |
| `git grep` секретов SMTP по репозиторию — только имена переменных в README и комментарии | AC-1 | manual | PASSED |
| Профиль test: `EmailSender` — заглушка, `JavaMailSender` нет; письмо читается `CapturedEmails.lastFor` (`MailStubProfileTest`) | AC-2 | auto | PASSED |
| `lastFor`/`allFor`, разные получатели, поиск по нормализованному адресу; `allFor` — снимок (`StubEmailSenderTest`) | AC-2 | auto | PASSED |
| 8 потоков × 200 писем 4 получателям — ни одно письмо не потеряно (`StubEmailSenderTest`) | AC-2 | auto | PASSED |
| `APP_MAIL_MODE=stub` при заданном `SPRING_MAIL_HOST` — единственный `EmailSender` = заглушка; `STUB`/`SMTP` без учёта регистра; неизвестный режим `mock` — старт падает с `app.mail.mode` (`MailEnvironmentConfigurationTest`) | AC-2, AC-5 | auto | PASSED |
| Лог заглушки: `kind` и адрес, без темы, тела, ссылки и маркера-токена; `EmailMessage.toString()` без содержимого (`StubEmailSenderTest`) | AC-3 | auto | PASSED |
| Закрытый порт SMTP ⇒ `Left(EmailDeliveryFailed)` без исключения, ERROR без токена и темы (`SmtpEmailSenderTest`) | AC-4 | auto | PASSED |
| Сервер отклоняет получателя (550 с маркером в тексте) ⇒ `Left`, в логе нет ни токена, ни темы, ни текста ответа сервера (`SmtpEmailSenderDeliveryTest`) | AC-3, AC-4 | auto | PASSED |
| «Зависший» SMTP (TCP принят, ответа нет) ⇒ `Left` за < 15 с при таймаутах 1 с (`SmtpEmailSenderDeliveryTest`) | AC-4 | auto | PASSED |
| Мутация: в лог ошибки добавлен `e.message` ⇒ тест «recipient rejected…» краснеет (правка откатана) | AC-3, AC-4 | manual | PASSED |
| `ApplicationContextRunner`: без/с невалидным/пробельным `from-address`, без/с пустым/относительным/`ftp`/`mailto` `base-url`, без `spring.mail.host` ⇒ ошибка с именем параметра; stub тоже требует `base-url` (`MailConfigurationTest`, `MailEnvironmentConfigurationTest`) | AC-5 | auto | PASSED |
| Приложение целиком, эксплуатационная конфигурация (без профиля test): без `APP_WEB_BASE_URL` / `APP_MAIL_FROM_ADDRESS` / `SPRING_MAIL_HOST` старт падает, причина с именем переменной — в исключении и логе старта; со всеми параметрами стартует в режиме smtp (`MailProductionStartupTest`) | AC-5 | auto | PASSED |
| `Content-Type: text/plain; charset=UTF-8`, кириллические тема/тело/имя отправителя без искажений после сериализации и после реальной SMTP-передачи (`SmtpEmailSenderTest`, `SmtpEmailSenderDeliveryTest`) | AC-6 | auto | PASSED |
| `WebLinks`: base URL со слешем/без, с путём, порт, `HTTPS` в верхнем регистре; строгое кодирование query (`+ = & / пробел`, кириллица), кириллический путь, пустое значение, порядок параметров, `{p1}` в значении не раскрывается, токен 4096 символов (`WebLinksTest`) | AC-6 | auto | PASSED |
| CR/LF в теме не добавляет заголовков и получателей (`SmtpEmailSenderDeliveryTest`) | AC-6 (риск) | auto | PASSED |
| Пустой `APP_MAIL_MODE` (`app.mail.mode=`) при остальных параметрах smtp (`MailEnvironmentConfigurationTest`, отключён — замечание З-1) | — | auto | SKIPPED |

- Прогон: `gradlew.bat clean build` (Docker) — **BUILD SUCCESSFUL**, 192 теста PASSED, 1 SKIPPED (З-1), 0 failed; ktlint и detekt чисты.
- Добавлено QA: `support/FakeSmtpServer.kt` (минимальный SMTP на loopback: приём, отказ 550, «зависание»);
  `mail/infrastructure/SmtpEmailSenderDeliveryTest.kt`, `mail/infrastructure/MailEnvironmentConfigurationTest.kt`,
  `mail/MailProductionStartupTest.kt` (новые); кейсы в `StubEmailSenderTest`, `WebLinksTest`.
- 2 minor повторного ревью кода исправлены в тестовом коде: `SeparateJvmAppMain` — `readlnOrNull() ?: exitProcess(2)`
  (EOF без сигнала — приложение не запускается); `LegalDocumentConcurrentStartupTest` — экземпляры создаются внутри `try`.
- AC-4, часть «пользовательская операция не падает»: в T03 вызывающих операций нет; контракт порта (`Left` вместо исключения
  при любом `MailException`, включая ошибки сборки письма) подтверждён, поведение операций проверяется в T04/T05.
- Вердикт: **DONE** — AC-1…AC-6 подтверждены, дефектов, нарушающих AC, нет.
- Найденные дефекты (шаги, ожидаемо, фактически):
  - **З-1 (low, замечание к T04, не нарушает AC):** пустой `app.mail.mode` — приложение стартует без `EmailSender`.
    Шаги: `ApplicationContextRunner` с `MailConfiguration` + `MailSenderAutoConfiguration` и `app.mail.mode=` (эквивалент
    `APP_MAIL_MODE=`), `app.web.base-url`, `app.mail.from-address`, `spring.mail.host` заданы. Ожидаемо: старт падает понятной
    ошибкой конфигурации или выбирается умолчание `smtp`. Фактически: старт успешен, бинов `EmailSender` — 0
    (`AppMailProperties.mode` = `SMTP` по умолчанию, но `@ConditionalOnProperty(havingValue = "smtp", matchIfMissing = true)`
    не срабатывает на присутствующее пустое значение). В T03 бин никем не используется; с T04 старт упадёт малопонятным
    `NoSuchBeanDefinitionException`. Предложение: выбирать реализацию по `AppMailProperties.mode` (одним `@Bean`) и включить
    тест `MailEnvironmentConfigurationTest > mode value > a blank mode does not start the application without an email sender`.

## Журнал
| Дата | Агент | Изменение статуса | Комментарий |
|------|-------|-------------------|-------------|
| 2026-10-24 | product-manager | — → DRAFT | Задача создана при декомпозиции MVP (PRD, раздел 12) |
| 2026-11-08 | architect | DRAFT → PLAN_REVIEW | Технический план: SMTP через spring-boot-starter-mail, режимы stub/smtp, EmailSender → Either, WebLinks, проверка конфигурации при старте (ADR-0011); EmailAddress перенесён сюда из T04 как тип получателя; «Зависит от»: F-001 → F-002/T02 (нужны Arrow из T02 и тестовый профиль/support из T01) |
| 2026-11-08 | tech-lead | PLAN_REVIEW → READY | Ревью плана: READY, 4 minor (AppMailProperties, WebProperties в shared, MessagingException вне catch) |
| 2026-11-08 | kotlin-backend-developer | READY → IN_PROGRESS | Ветка F-002/T03 от main (1.0.6, T01 и T02 слиты) |
| 2026-11-08 | kotlin-backend-developer | IN_PROGRESS → IN_REVIEW | EmailAddress, порт EmailSender, StubEmailSender/SmtpEmailSender, AppMailProperties, WebProperties/WebLinks в shared, проверка конфигурации при старте; 4 minor ревью плана учтены; закрыты 2 low-замечания T02 (WARN при проигранной вставке, SQLState 08*/28* в анализаторе); стабилизирован LegalDocumentConcurrentStartupTest; `gradlew.bat clean build` зелёный (169/169) |
| 2026-11-08 | tech-lead | IN_REVIEW → CHANGES_REQUESTED | Ревью кода: `clean build` зелёный (169/169), AC-1…AC-6 и отклонения от плана приняты, исправления T02 приняты, сценарий гонки в `LegalDocumentConcurrentStartupTest` не ослаблен; 1 major — тест всё ещё флакает (изолированно 1/4 красный: гонка `LogbackMetrics` → `LoggerContext.addListener`), 3 minor |
| 2026-11-08 | kotlin-backend-developer | CHANGES_REQUESTED → IN_REVIEW | Круг 1: [major] `LegalDocumentConcurrentStartupTest` — оба экземпляра в отдельных JVM-процессах (`SeparateJvmApp`, одновременный старт по сигналу через stdin), `runConcurrently` удалён; 10/10 изолированных прогонов зелёные; 3 minor исправлены (чтение `src/main/resources`, `shouldBeInstanceOf<String>()`, KDoc `WebLinks`); `gradlew.bat clean build` зелёный (169/169) |
| 2026-11-08 | tech-lead | IN_REVIEW → IN_TESTING | Повторное ревью кода (круг 1): `clean build` зелёный (169/169), изолированно 10/10 зелёных `LegalDocumentConcurrentStartupTest`, утечек дочерних JVM нет; major закрыт (отдельные JVM-процессы, сценарий не ослаблен), 3 minor исправлены; 2 новых minor (EOF stdin в `SeparateJvmAppMain`, закрытие первого процесса при сбое второго `launch`) |
| 2026-11-08 | qa-engineer | IN_TESTING → DONE | Тестирование: 18 кейсов (16 auto + 2 manual) + 1 отключённый; AC-1…AC-6 подтверждены; добавлены `FakeSmtpServer`, `SmtpEmailSenderDeliveryTest`, `MailEnvironmentConfigurationTest`, `MailProductionStartupTest`, кейсы в `StubEmailSenderTest`/`WebLinksTest`; 2 minor ревью исправлены в тестах; `clean build` зелёный (192 PASSED, 1 SKIPPED); замечание З-1 (low, пустой `APP_MAIL_MODE`) — к T04 |
