# Данные и ER-диаграмма

Схема соответствует SQL-файлам `backend/src/main/resources/db/001-create-projects.sql`,
`002-create-deployments.sql` и `003-create-auth.sql`. Скрипты инициализируют схему
при запуске; отдельного инструмента версионирования миграций пока нет.

```mermaid
erDiagram
    users o|--o{ projects : owns
    users ||--o{ sessions : authenticates
    projects ||--o{ deployments : contains
    projects ||--o| project_publications : publishes
    deployments ||--o| project_publications : selected

    users {
        uuid id PK
        varchar username UK
        text password_hash
        timestamptz created_at
    }
    sessions {
        char token_hash PK
        uuid user_id FK
        timestamptz expires_at
    }
    projects {
        uuid id PK
        varchar name
        timestamptz created_at
        uuid owner_id FK "nullable for legacy projects"
    }
    deployments {
        uuid id PK
        uuid project_id FK
        timestamptz created_at
        integer file_count
        bigint total_bytes
    }
    project_publications {
        uuid project_id PK, FK
        uuid deployment_id FK
    }
```

## Таблицы и ограничения

| Таблица | Назначение и ограничения |
| --- | --- |
| `users` | UUID аккаунта; уникальный `username` до 32 символов; хеш пароля и дата регистрации. Нормализация логина выполняется приложением |
| `sessions` | 64-символьный хеш токена — PK; обязательный `user_id`; срок действия. FK на пользователя содержит `ON DELETE CASCADE` |
| `projects` | UUID, имя до 80 символов, дата и nullable `owner_id`. CHECK имени проверяет длину после `btrim`; новые проекты получают владельца из сессии |
| `deployments` | Метаданные версии: проект, дата, `file_count > 0`, `total_bytes >= 0`. Дополнительно `UNIQUE(project_id, id)` |
| `project_publications` | Одна выбранная версия на проект; PK — `project_id`; составной FK `(project_id, deployment_id)` на `deployments(project_id, id)` |

Владелец у проекта может отсутствовать только в сохранённых старых данных.
Составной FK публикации не позволяет выбрать версию другого проекта. Таблица
версий не содержит `is_active`: API вычисляет `isActive` относительно публикации.
У проекта без публикации нет строки в `project_publications`.

Для поиска проектов есть индекс `(owner_id, created_at DESC)`, для удаления
истёкших сессий — индекс `expires_at`. Первичные и уникальные ограничения также
имеют индексы PostgreSQL. Истёкшие сессии не авторизуют запросы; их записи очищаются
при сохранении новой сессии.

## Связь с файлами

HTML, CSS, JS и изображения не хранятся в PostgreSQL. Каталог версии —
`DATA_DIR/deployments/<deployment.id>/`, временная распаковка — `DATA_DIR/staging/`.
Ссылка на сайт строится из `SITE_BASE_URL` и ID проекта, поэтому переименование
и переключение версии не меняют адрес.

`total_bytes` — сумма размеров распакованных файлов; `file_count` — число файлов.
Это не размер исходного ZIP и не число всех записей архива: каталог тоже является
записью ZIP, но не учитывается как файл версии.

Удаление проекта выполняется явно в транзакции: публикация → версии → проект.
FK этих трёх таблиц не используют `ON DELETE CASCADE`. Затем запускается очистка
файлов без записей в `deployments`; при сбое она повторяется. Удаление проекта не
удаляет аккаунт или его сессии. Подробнее: [жизненный цикл](project-lifecycle.md).

## Данные в API

Имена полей JSON записываются в camelCase, SQL — в snake_case. `Project.ownerId`
соответствует `projects.owner_id`. `DeploymentVersion.isActive` и `Publication.url`
вычисляются приложением. Пароль, `password_hash` и `token_hash` не входят в DTO
пользователя; исходный токен возвращается при успешном входе или регистрации.

Форматы DTO: [OpenAPI](openapi.yaml). Аккаунт и права: [аутентификация](authentication.md).
