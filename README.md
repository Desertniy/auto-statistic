# auto-statistic

Kotlin backend: Spring Boot 4, PostgreSQL 18. Архитектура — [`docs/architecture/overview.md`](docs/architecture/overview.md),
процесс разработки — [`docs/WORKFLOW.md`](docs/WORKFLOW.md), стандарты кода — [`docs/architecture/conventions.md`](docs/architecture/conventions.md).

## Требования к окружению

- **JDK 17** (Gradle toolchain; Gradle Wrapper в репозитории — отдельная установка Gradle не нужна).
- **Docker** (Docker Desktop на Windows/macOS или Docker Engine на Linux) — **обязателен для `./gradlew build`**:
  интеграционные тесты поднимают PostgreSQL 18 в контейнере через Testcontainers. Без запущенного Docker сборка красная.
- Для локального запуска приложения — Docker Compose (входит в Docker Desktop).

## Сборка и тесты

```shell
./gradlew build          # Windows: gradlew.bat build — компиляция, тесты, ktlint, detekt
```

- Тесты работают с PostgreSQL той же мажорной версии, что и в эксплуатации (`postgres:18-alpine`); схема создаётся
  миграциями Flyway автоматически, ручных скриптов нет.
- Профиль `test` (`src/test/resources/application-test.yaml`) включается для всех тестов в `build.gradle.kts`.
  **Запускайте тесты через Gradle** (в IntelliJ IDEA: *Settings → Build Tools → Gradle → Run tests using: Gradle*).
  Если спецификация запускается без Gradle (например, плагином Kotest), задайте JVM-параметр
  `-Dspring.profiles.active=test`, иначе приложение потребует `DB_URL`.
- Изоляция данных между тестами (ADR-0007): все Spring-контексты делят один контейнер, поэтому каждый тест работает
  с уникальными данными (`support/TestData.uniqueEmail()`) и проверяет только «свои» строки. Тест, меняющий глобальное
  состояние (останавливает БД, перезапускает приложение, добавляет глобальные данные), работает на собственном контейнере
  (`support/PostgresContainers`, `support/DedicatedPostgresConfiguration`, `support/AppRunner`).
- Testcontainers находит Docker автоматически. Если нет (нестандартный сокет, удалённый Docker), задайте `DOCKER_HOST`
  или настройки `TESTCONTAINERS_*` / `~/.testcontainers.properties` — см. документацию Testcontainers
  «Docker host detection».

## Локальный запуск

```shell
docker compose up -d                                              # PostgreSQL 18 из compose.yaml
./gradlew bootRun --args='--spring.profiles.active=local'         # Windows: gradlew.bat bootRun --args="--spring.profiles.active=local"
```

Профиль `local` (`src/main/resources/application-local.yaml`) подключается к БД из `compose.yaml`
(`localhost:5432/auto_statistic`, пользователь и пароль `auto_statistic` — только для локальной разработки).
Проверка: `GET http://localhost:8080/actuator/health` — `{"status":"UP","components":{"db":{"status":"UP"},…}}`.
Остановка: `docker compose down` (данные сохраняются в томе `postgres-data`; `docker compose down -v` удаляет их).

> **Порт 5432 занят?** Если на машине установлен свой PostgreSQL (служба `postgres`), `docker compose up` может пройти,
> но приложение подключится к чужому серверу и упадёт с `password authentication failed for user "auto_statistic"`.
> Проверка: `netstat -ano | findstr :5432` (Windows) или `lsof -i :5432` (Linux/macOS). Решения: остановить локальную
> службу PostgreSQL либо опубликовать контейнер на другом порту (в `compose.yaml` — `"5433:5432"`, не коммитить) и запустить
> приложение с `--spring.datasource.url=jdbc:postgresql://localhost:5433/auto_statistic` в `--args`.

## Конфигурация эксплуатации

Без профиля приложение использует эксплуатационные значения; параметры подключения к БД — **только из окружения**,
значений по умолчанию нет (без них старт завершается ошибкой):

| Переменная     | Назначение                                                          |
|----------------|---------------------------------------------------------------------|
| `DB_URL`       | JDBC URL, например `jdbc:postgresql://db-host:5432/auto_statistic` (без пароля) |
| `DB_USERNAME`  | Пользователь БД                                                     |
| `DB_PASSWORD`  | Пароль БД (секрет: не хранится в репозитории)                       |

- Структура БД создаётся и обновляется миграциями Flyway (`src/main/resources/db/migration`) при старте приложения.
- Недоступная при старте БД — быстрая ошибка старта, а не зависание: таймауты драйвера `connectTimeout` (TCP) и
  `loginTimeout` (всё установление соединения, включая SSL и аутентификацию) — 5 с, Hikari `connection-timeout` — 5 с;
  пароль в логах не выводится. Без `DB_*` старт завершается сообщением со списком незаданных переменных.
- `GET /actuator/health` показывает статус компонентов (в т.ч. `db`) без деталей; при недоступной БД — `503`, `DOWN`.

### Письма и ссылки на веб-интерфейс

Письма (подтверждение email и уведомления) отправляются через любой SMTP-провайдер
([ADR-0011](docs/architecture/adr/ADR-0011-email-smtp-stub.md)); провайдер с обработкой данных в РФ выбирается
параметрами окружения, без изменения кода. Письма — на русском, `text/plain; charset=UTF-8`.

| Переменная               | Назначение                                                                                   | Умолчание |
|--------------------------|----------------------------------------------------------------------------------------------|-----------|
| `APP_WEB_BASE_URL`       | Базовый адрес веб-интерфейса для ссылок в письмах, абсолютный `http(s)` URL (`https://app.example.ru`) | нет, обязателен |
| `APP_MAIL_MODE`          | `smtp` — отправка через SMTP; `stub` — письма не уходят наружу (только разработка)            | `smtp`    |
| `APP_MAIL_FROM_ADDRESS`  | Адрес отправителя                                                                             | нет, обязателен при `smtp` |
| `APP_MAIL_FROM_NAME`     | Имя отправителя                                                                               | `auto-statistic` |
| `SPRING_MAIL_HOST`       | SMTP-хост провайдера                                                                          | нет, обязателен при `smtp` |
| `SPRING_MAIL_PORT`       | SMTP-порт (обычно `587` со STARTTLS)                                                          | `25`      |
| `SPRING_MAIL_USERNAME`   | Логин SMTP                                                                                    | нет       |
| `SPRING_MAIL_PASSWORD`   | Пароль SMTP (секрет: не хранится в репозитории)                                               | нет       |

- Без `APP_WEB_BASE_URL`, а в режиме `smtp` — без `APP_MAIL_FROM_ADDRESS` или `SPRING_MAIL_HOST` старт завершается
  ошибкой конфигурации с именем параметра: письма с пустыми параметрами не отправляются.
- STARTTLS включён (`mail.smtp.starttls.enable`), таймауты соединения, чтения и записи SMTP — 5 с. Недоступность почты
  не влияет на `/actuator/health`; сбой отправки пишется в лог (ERROR: тип письма, получатель, класс ошибки), а
  пользовательская операция завершается обычным ответом — письмо можно запросить повторно там, где это предусмотрено.
- В лог не попадают тема, текст и ссылки писем (в них одноразовые токены).
- Профили `local` и `test` работают в режиме `stub` с `app.web.base-url: http://localhost:3000`: письма хранятся
  в памяти приложения (тесты читают их через `CapturedEmails`), в лог — только `Email captured by stub: kind=…, to=…`.

Проверить настоящую отправку локально можно через [Mailpit](https://mailpit.axllent.org/) (необязательно):

```shell
docker run -d --name mailpit -p 1025:1025 -p 8025:8025 axllent/mailpit
./gradlew bootRun --args='--spring.profiles.active=local --app.mail.mode=smtp --app.mail.from-address=noreply@localhost.test --spring.mail.host=localhost --spring.mail.port=1025 --spring.mail.properties.mail.smtp.starttls.enable=false'
```

Письма видны в веб-интерфейсе Mailpit: `http://localhost:8025`.

### Документы политики и согласия

Политика конфиденциальности и согласие на обработку персональных данных хранятся версиями в БД
(`legal_document_version`) и публично доступны: `GET /api/v1/legal-documents/current` (текущие версии) и
`GET /api/v1/legal-documents/{versionId}` (любая опубликованная версия). По умолчанию опубликованы тексты-заглушки
(`privacy-policy-stub-1`, `personal-data-consent-stub-1`, `stub: true`) из `src/main/resources/legal/`.

При каждом старте версии из конфигурации `app.legal.documents` синхронизируются с БД — **только добавлением**:

- **Опубликованная версия неизменяема** (на неё ссылаются согласия пользователей). Новый текст — это новая версия
  с новым `id`, а не правка файла существующей. Попытка изменить опубликованную версию (тот же `id`, другой текст,
  тип, дата или `stub`) не применяется: в лог пишется ERROR
  `Legal document version '<id>' is already published and immutable; configured change of [...] ignored`, приложение
  запускается с прежним текстом. Так же (ERROR, без остановки) обрабатываются версия на уже занятую дату того же типа,
  неверный `id` (`^[a-z0-9][a-z0-9.-]{0,63}$`), пустой текст и повтор одного `id` в списке.
- Текущая версия типа — с самой поздней датой `effective-from`, не позже сегодняшней московской даты. Версию можно
  опубликовать заранее, с будущей датой.
- **Старт завершается ошибкой**, если файл `text-location` не читается (сообщение называет `id` версии и путь) или
  если у какого-либо типа нет действующей версии.
- Версии, удалённые из конфигурации, остаются в БД.

Как оператору добавить версию: положить текст (UTF-8) рядом с приложением и запустить его со своим файлом конфигурации
`--spring.config.additional-location=file:/etc/auto-statistic/legal.yaml`. Списки в Spring Boot заменяются целиком,
поэтому в файле перечисляются **все** версии — прежние и новая:

```yaml
app:
  legal:
    documents:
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
      - id: privacy-policy-2026-12
        type: PRIVACY_POLICY
        effective-from: 2026-12-01
        stub: false
        text-location: file:/etc/auto-statistic/privacy-policy-2026-12.md
```

### Размещение данных (FR-PD-1)

**Эксплуатационная БД, её резервные копии и логи, содержащие персональные данные, размещаются на территории РФ**
(требование 152-ФЗ о локализации ПДн граждан РФ). Это требование к развёртыванию и эксплуатации.

Решение по хранилищу — [ADR-0007](docs/architecture/adr/ADR-0007-postgresql-flyway-jdbcclient.md).
