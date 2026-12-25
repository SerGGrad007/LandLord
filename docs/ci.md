# Непрерывная интеграция

Workflow `.github/workflows/ci.yml` запускается при каждом `push`, открытии или
обновлении pull request и вручную через GitHub Actions. Проверки работают на
Ubuntu 24.04 с JDK 21. Gradle запускается через Wrapper из репозитория.

## Что проверяется

Два независимых задания выполняются параллельно:

| Задание | Проверки |
| --- | --- |
| Kotlin lint | `ktlintCheck`: Kotlin-код и Gradle Kotlin DSL во всех модулях |
| Build and tests | Сборка backend с веб-панелью, обычные тесты backend, тесты PostgreSQL, тесты `shared` на JVM и JavaScript |

Сборка выполняется задачей `:backend:assemble`. Тесты запускаются отдельно через
`:backend:test`, `:backend:databaseTest`, `:shared:jvmTest` и `:shared:jsNodeTest`.
Флаг `--continue` позволяет выполнить независимые задачи после ошибки, но не
скрывает её: задание всё равно завершается неуспешно. Ошибка линтера также делает
workflow неуспешным. Автоматического исправления кода в CI нет.

Для интеграционных тестов GitHub Actions создаёт отдельный PostgreSQL 17 и ждёт
его готовности. Пароль `landlord-ci-only` относится только к временной тестовой
базе. Локальные `.env`, пароли, Docker volumes и опубликованные сайты пользователя
не используются. GitHub Secrets для этого workflow не нужны.

Проверки доступа включают отсутствие доступа к чужим проектам, истории, загрузке
ZIP и переключению версии. Проверяются вход, выход и истечение сессии. CI не
проверяет интерфейс в настоящем браузере и не собирает Docker-образ: отдельная
ручная проверка четвёртого патча по-прежнему нужна.

## Как посмотреть результат

1. Выполните commit и push.
2. Откройте [Actions репозитория](https://github.com/SerGGrad007/LandLord/actions).
3. Выберите запуск **LandLord CI** для своего коммита.
4. При ошибке откройте красное задание и первый упавший шаг.
5. В разделе **Artifacts** доступны `lint-reports` и `test-reports`.

Отчёты хранятся 7 дней и загружаются также после неуспешных проверок, если успели
появиться. При ошибке скачивания зависимостей или конфигурации Gradle отчётов может
не быть — используйте лог шага. Новый push в ту же ветку отменяет предыдущий
незавершённый запуск этого workflow.

Workflow только читает репозиторий: он не делает коммиты, не публикует образы
и не развёртывает приложение. Запрет слияния при красном CI настраивается отдельно
в GitHub Rulesets; YAML сам по себе такого запрета не устанавливает.

## Локальные команды

Проверка оформления:

```powershell
.\gradlew.bat ktlintCheck
```

Автоформатирование, которое изменяет исходники:

```powershell
.\gradlew.bat ktlintFormat
```

Сборка и тесты аналогично CI:

```powershell
.\gradlew.bat --continue :backend:assemble :backend:test :backend:databaseTest :shared:jvmTest :shared:jsNodeTest
```

Для последней команды локально нужны JDK 21, запущенная PostgreSQL и переменные
подключения из [инструкции запуска](web-client.md). Эти команды выполняются
пользователем по необходимости.

## Правила оформления и версии

Используются Gradle-плагин ktlint `15.0.1` и движок ktlint `2.0.0`.
`.editorconfig` задаёт стиль `intellij_idea`, отступы, окончания строк и форматирование.
Максимальная длина строки не ограничивается, чтобы не разбивать длинные строки
интерфейса и SQL. Импорты со звёздочкой разрешены. Остальные стандартные правила
ktlint остаются включёнными; baseline с игнорируемыми нарушениями не используется.

Actions закреплены полными SHA коммитов, соответствовавшими следующим версиям
при подготовке workflow:

| Action | Версия |
| --- | --- |
| `actions/checkout` | `v6` |
| `actions/setup-java` | `v5` |
| `gradle/actions/setup-gradle` | `v5` |
| `actions/upload-artifact` | `v6` |

При обновлении Actions меняйте SHA на проверенный коммит новой версии.
`setup-gradle` управляет кешем Gradle и проверяет Gradle Wrapper.

Документация: [GitHub Actions и Gradle](https://docs.github.com/en/actions/tutorials/build-and-test-code/java-with-gradle),
[PostgreSQL в Actions](https://docs.github.com/en/actions/tutorials/use-containerized-services/create-postgresql-service-containers),
[ktlint](https://ktlint.github.io/ktlint/2.0.0/).
