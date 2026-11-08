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

### Размещение данных (FR-PD-1)

**Эксплуатационная БД, её резервные копии и логи, содержащие персональные данные, размещаются на территории РФ**
(требование 152-ФЗ о локализации ПДн граждан РФ). Это требование к развёртыванию и эксплуатации.

Решение по хранилищу — [ADR-0007](docs/architecture/adr/ADR-0007-postgresql-flyway-jdbcclient.md).
