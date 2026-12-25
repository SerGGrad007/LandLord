# LandLord web client

The `web` module is a Kotlin/JS browser application. Its Russian management UI
creates projects, uploads ZIP files, opens publications and activates saved versions.
It shares serializable API contracts with the backend through the `shared` module.

## Run locally with Gradle

For the full Docker setup, see [Docker instructions](docker.md).
Stop a running application container with `docker compose stop app` before starting
the backend locally, so ports 8080 and 8081 are free.

Run these commands from the repository root with JDK 21 and Docker Desktop:

```powershell
$env:DATABASE_USER = "platform"
$env:DATABASE_PASSWORD = "local-platform-dev"
$env:DATABASE_HOST_PORT = "15432"
$env:DATABASE_URL = "jdbc:postgresql://127.0.0.1:15432/platform"
docker compose up -d --wait db
.\gradlew.bat :backend:build
.\gradlew.bat :backend:databaseTest
.\gradlew.bat :backend:run
```

Use the database password you originally configured, if it differs from the example.
Keep DATABASE_HOST_PORT and the port in DATABASE_URL aligned. See
[configuration](configuration.md) for all environment variables and `.env` behavior.
Open http://localhost:8080/ in a current Chrome, Edge or Firefox browser.
`/health` remains a separate server liveness endpoint.

The first build needs internet access to download Kotlin/JS, Node.js, Yarn and
webpack dependencies. Gradle manages Node.js and Yarn; a separate manual install
is not required. Keep the generated `kotlin-js-store/yarn.lock` in Git after the
first successful build, so later npm dependency resolutions use the same lock.

The backend's `processResources` consumes the web module's `webDistribution`
artifact. Gradle builds `:web:jsBrowserDistribution` and copies its files to the
backend's `web` resource package. `:backend:run`, distributions and the JAR therefore
use the same assembled client. A separate development server and CORS are not needed.
After changing web sources, stop and restart `:backend:run` to rebuild assets.
For Docker, rebuild with `docker compose up --build -d --wait`.

The management application and API share port 8080. Published, user-uploaded
sites remain on port 8081 with their existing browser restrictions. The UI never
embeds uploaded HTML into the management document. The panel requires sign-in; project management is restricted to the owner.
Published sites remain accessible without sign-in. This is still a local prototype;
keep the existing localhost binding. See [authentication](authentication.md).

## Manual acceptance check

1. Register an account or sign in, then create a uniquely named test project.
2. Verify that empty states explain how to create a project and upload a ZIP.
3. Package the example site from a second PowerShell window:

   ```powershell
   $zip = Join-Path $env:TEMP ("site-" + [guid]::NewGuid().ToString() + ".zip")
   Compress-Archive -Path .\examples\site\* -DestinationPath $zip
   $zip
   ```

4. Choose that ZIP or drop it onto the upload area. Publish it. Check the progress,
   active version, file count and size. Open the site and use its example button.
5. Upload a second archive with a different title. Verify that the new version is active.
6. Activate the earlier version. First cancel the confirmation, then confirm it.
   The same publication URL must show the earlier content after a refresh.
7. Refresh the panel and restart the backend. The selected project is encoded in
   the URL hash and its history must still come from PostgreSQL.
8. Search by a name and a partial UUID. Try an empty search result and duplicate names.
9. Create a name such as `<img src=x onerror=alert(1)>`. It must be displayed literally.
10. Try a non-ZIP file, an empty ZIP, a ZIP without root index.html, and an archive
    above 10 MiB. Verify useful errors and that the previous publication remains active.
11. Stop the backend and use Refresh. The panel must report the failed request.
    Start it again and refresh. After an interrupted upload, refresh before retrying:
    the server may have committed even if the response did not reach the browser.
12. Check keyboard navigation, the dialog's Escape/cancel behavior, a narrow
    390px viewport, long names and URLs, and horizontal scrolling of the version table.

## Implementation

- `AuthScreen.kt`: registration, sign-in and sign-out controls.
- `AuthSession.kt`: current session token in memory and tab sessionStorage.
- `Api.kt`: Bearer authentication, XMLHttpRequest wrapped in suspending functions, JSON conversion and
  upload progress. Requests time out after two minutes; mutations are never retried automatically.
- `shared/src/commonMain`: request and response models shared by JVM and JS.
- `ApiErrors.kt`: client exceptions and Russian messages for API errors.
- `Dom.kt`: DOM helpers, local date formatting and binary byte units.
- `Main.kt`: selection, asynchronous operations, stale-response protection and rendering.
- `index.html`: semantic shell, forms and native activation dialog.
- `styles.css`: dark theme and responsive layout, without external fonts or UI libraries.

JSON uses typed `kotlinx.serialization` models; only browser interoperability uses `dynamic`. Display names and file names
are inserted with `textContent`, never `innerHTML`. Publication links allow only
HTTP(S) and open with `noopener noreferrer`. Clipboard failure leaves the visible
URL available for manual copying. Native dialogs require a current browser.

History and current publication are read through two existing API requests. If a
concurrent upload makes them inconsistent, the client asks for a refresh instead
of presenting a version absent from the returned history. Changes in another tab
are visible after refreshing; this prototype does not poll automatically.

The progress bar measures the ZIP transfer. At 100%, the server still needs to
validate and publish it; the text explicitly distinguishes these phases.

`WebRoutesTest` checks the HTML/CSS and API coexistence and that unknown routes or
private resources are not served as the page. It does not replace the browser
acceptance check or real PostgreSQL tests.

Account isolation and session revocation scenarios are described in [authentication](authentication.md).
