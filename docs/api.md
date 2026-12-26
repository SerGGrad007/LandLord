# HTTP API LandLord

Машиночитаемый контракт: [openapi.yaml](openapi.yaml), OpenAPI 3.0.3. Файл можно
импортировать в совместимый редактор OpenAPI или API-клиент. Маршруты `/swagger`
и `/openapi.yaml` в backend не добавлены: это документация в Git.
Внешний Swagger UI может блокировать вызовы localhost из-за CORS или mixed content;
для запросов используйте локальный API-клиент, PowerShell или curl.

## Адреса и авторизация

- `http://localhost:8080` — панель, `/health` и API управления.
- `http://localhost:8081` — опубликованные сайты; для них в OpenAPI задан отдельный `servers`.
- `Authorization: Bearer <token>` — для API управления, кроме регистрации и входа.
- JSON-запросы используют `application/json`, загрузка сайта — `application/zip`.

Это адреса по умолчанию; при других настройках замените URL в API-клиенте.
Токен — случайная строка из 64 hex-символов, не JWT, срок действия — 24 часа.
Регистрация и вход возвращают `AuthResponse`: `user`, `token`, `expiresAt`.
Выход удаляет только текущую сессию. `/me` возвращает `User` без токена и хешей.

## Операции

| Метод и путь | Успех | Назначение |
| --- | --- | --- |
| `GET /health` | 200, текст OK | Проверка HTTP-сервера, не БД |
| `POST /api/auth/register` | 201, AuthResponse | Регистрация и сессия |
| `POST /api/auth/login` | 200, AuthResponse | Вход и новая сессия |
| `GET /api/auth/me` | 200, User | Текущий аккаунт |
| `POST /api/auth/logout` | 204 | Выход из текущей сессии |
| `GET /api/projects` | 200, Project[] | Свои проекты без пагинации |
| `POST /api/projects` | 201, Project | Создать; Location содержит относительный путь проекта |
| `GET /api/projects/{id}` | 200, Project | Прочитать свой проект |
| `PATCH /api/projects/{id}` | 200, Project | Переименовать через JSON с `name` |
| `DELETE /api/projects/{id}` | 204 | Удалить проект и все версии |
| `GET /api/projects/{id}/deployments` | 200, DeploymentVersion[] | История по дате и ID по убыванию |
| `POST /api/projects/{id}/deployments` | 201, Publication | Загрузить ZIP, создать и активировать версию |
| `DELETE /api/projects/{id}/deployments/{deploymentId}` | 204 | Удалить неактивную версию |
| `GET /api/projects/{id}/publication` | 200, Publication | Активная версия и адрес |
| `PUT /api/projects/{id}/publication` | 200, Publication | Активировать через JSON с `deploymentId` |

Ответы 204 не содержат JSON. `Publication` содержит вложенный `deployment` и `url`;
история — плоские записи с `isActive`. Владелец создаваемого проекта берётся из
сессии. Передавать `ownerId` в запросе нельзя. Имена обрезаются по краям и должны
иметь длину 1–80 кодовых единиц UTF-16 после trim.

Чужой и неизвестный проект дают одинаковый `404 PROJECT_NOT_FOUND`. Для своего
проекта без публикации — `404 NOT_PUBLISHED`. Версия другого проекта или удалённая
версия — `404 DEPLOYMENT_NOT_FOUND`. Повторный DELETE даёт 404; повторный выход
с аннулированным токеном — 401. Повторная активация текущей версии допустима.

## ZIP и публичные сайты

Загрузка принимает ZIP непосредственно в теле запроса, без JSON, base64 и multipart.
Лимиты: 10 МиБ в ZIP, 50 МиБ распакованных файлов, 1000 записей с учётом каталогов.
В корне обязателен `index.html`. Пример PowerShell после получения токена:

```powershell
$base = "http://localhost:8080"
$projectId = Read-Host "ID своего проекта"
$token = Read-Host "Токен сессии"
$zip = Read-Host "Полный путь к ZIP"
$headers = @{ Authorization = "Bearer " + $token }
Invoke-RestMethod -Method Post -Uri "$base/api/projects/$projectId/deployments" -Headers $headers -ContentType "application/zip" -InFile $zip
```

Сервер сайтов не требует токен:

| Путь на порту 8081 | Поведение |
| --- | --- |
| `/sites/{projectId}` | Для корректного UUID перенаправляет 302 на адрес со слешем; существование сайта на этом шаге не проверяется |
| `/sites/{projectId}/` | `index.html` активной версии или 404 |
| `/sites/{projectId}/{assetPath}` | Файл или 404; вложенные пути поддерживаются; каталог с index.html может перенаправить 302 на URL со слешем |

Параметр `assetPath` условно обозначает несколько сегментов пути; некоторые
OpenAPI-клиенты экранируют слеши. В таком случае используйте URL напрямую, например
`http://localhost:8081/sites/<ID>/assets/style.css`. SPA fallback отсутствует.

## Ошибки

API возвращает `{"code":"...","message":"..."}`. Сообщение может быть на английском;
панель переводит коды в текст для пользователя. Сервер сайтов возвращает текст
`Not found` или `Site unavailable`, а не `ApiError`.

| HTTP | Основные коды |
| --- | --- |
| 400 | INVALID_REQUEST, INVALID_NAME, INVALID_ID, INVALID_DEPLOYMENT_ID, INVALID_ZIP, INVALID_USERNAME, INVALID_PASSWORD |
| 401 | UNAUTHENTICATED, INVALID_CREDENTIALS |
| 404 | PROJECT_NOT_FOUND, DEPLOYMENT_NOT_FOUND, NOT_PUBLISHED |
| 409 | USERNAME_TAKEN, ACTIVE_DEPLOYMENT, DEPLOYMENT_FILES_UNAVAILABLE |
| 413 | AUTH_BODY_TOO_LARGE, UPLOAD_LIMIT_EXCEEDED |
| 415 | UNSUPPORTED_MEDIA_TYPE |
| 429 | AUTH_RATE_LIMITED, AUTH_BUSY, UPLOAD_BUSY |
| 500 | INTERNAL_ERROR |

Тело входа/регистрации ограничено 8192 байтами; общий лимит попыток — 20 в минуту
с адреса, определённого сервером. Auth-ошибки 429 содержат `Retry-After: 60`,
401 — `WWW-Authenticate: Bearer`. Данные сессии и управления проектами выдаются
с `Cache-Control: no-store`.

Связанные документы: [аккаунты](authentication.md), [данные](data-model.md),
[жизненный цикл проектов](project-lifecycle.md).
