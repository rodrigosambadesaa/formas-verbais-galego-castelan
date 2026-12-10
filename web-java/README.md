# Buscador ES-GL con backend Java 21

Interfaz web server-side (SSR) y API JSON de solo lectura construida con **Java 21 estándar** (`jdk.httpserver`), sin dependencias de terceros, con funcionalidad equivalente al resto de clientes del repositorio y endurecimiento de seguridad conforme a **OWASP Top 10**.

## Endpoints

- `GET /`: interfaz web HTML renderizada en servidor (búsqueda de pares y formas, filtros por tiempo y persona, ordenación y paginación acotada a 300 elementos).
- `GET /styles.css`: hoja de estilos servida desde el classpath (sin acceso al sistema de archivos por ruta de usuario).
- `GET /api/alignments`: consulta JSON de solo lectura con los mismos filtros (`pairSearch`, `alignmentSearch`, `tense`, `person`, `selectedPair`, `limit`).
- `GET /health`: estado de salud del servicio y recuento del corpus cargado.

## Controles de seguridad (OWASP Top 10)

| Categoría OWASP | Medidas implementadas |
| --- | --- |
| **A01 Broken Access Control** | Lista blanca estricta de rutas (`/`, `/styles.css`, `/api/alignments`, `/health`) y métodos (`GET`, `HEAD`); rechazo de path traversal (`..`, `%2e`, `%2f`, `%5c`, `\0`); contenedor con usuario no-root (`10001`), `read_only: true`, `cap_drop: [ALL]` y `no-new-privileges:true`. |
| **A02 Cryptographic Failures** | Sin secretos hardcodeados ni exposición de datos sensibles; soporte HSTS automático tras proxy HTTPS (`X-Forwarded-Proto: https` o `ENABLE_HSTS=true`); `Cache-Control: no-store` en HTML y JSON. |
| **A03 Injection** | Escapado estricto HTML (`& < > " ' /`), URL y JSON (`< > &` escapados); validación por longitud y listas blancas (`tense`, `person`, campos de ordenación); cero SQL, cero llamadas a shell y cero reflexión sobre entradas de usuario; sanitización CRLF en logs. |
| **A04 Insecure Design** | Dataset inmutable cargado en memoria al arranque; `RateLimiter` por IP con memoria acotada (`429 Too Many Requests` + `Retry-After`); pool de hilos acotado; límites de URI (`2048`), parámetros (`20`) y resultados (`300`); rechazo de cuerpos en `GET/HEAD` (`413`). |
| **A05 Security Misconfiguration** | Cabeceras de seguridad en **todas** las respuestas (incluidos errores): `Content-Security-Policy` (`script-src 'none'`, `frame-ancestors 'none'`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`, `CORP`, `COOP`, `X-Permitted-Cross-Domain-Policies: none`; sin fugas de stack traces ni versiones. |
| **A06 Vulnerable and Outdated Components** | **Cero dependencias externas** en tiempo de ejecución y test; imagen base `eclipse-temurin:21-jre-alpine` con `apk upgrade` y mitigación de Java4Shell (`-XX:-UseBASE64Intrinsics`, ver `SECURITY.md`). |
| **A07 Identification and Authentication Failures** | Servicio público de solo lectura y sin estado: no emite cookies de sesión ni usa credenciales por defecto. |
| **A08 Software and Data Integrity Failures** | Cero deserialización nativa de Java (`ObjectInputStream`); rutas de corpus verificadas mediante `toRealPath()` dentro del directorio permitido y límite máximo de tamaño; build multi-stage con puerta de pruebas en compilación. |
| **A09 Security Logging and Monitoring Failures** | Logs estructurados en JSON con eventos de seguridad (`method_not_allowed`, `suspicious_path`, `rate_limited`, `uri_too_long`, `validation_failed`) sanitizados frente a log forging + endpoint `/health` y `HEALTHCHECK` Docker. |
| **A10 Server-Side Request Forgery (SSRF)** | El servidor no realiza ninguna conexión saliente de red ni acepta URLs o rutas de archivo del cliente. |

## Ejecución con Docker

```powershell
docker compose up --build web-java
```

Disponible en `http://localhost:28184`.

## Ejecución y pruebas en local (JDK 21+)

```powershell
$env:JAVA_TOOL_OPTIONS = '-XX:-UseBASE64Intrinsics'
mkdir .\web-java\build\classes, .\web-java\build\test-classes -Force
javac --release 21 -Xlint:all -Werror -encoding UTF-8 -d .\web-java\build\classes (Get-ChildItem .\web-java\src\main\java -Recurse -Filter *.java).FullName
Copy-Item -Recurse -Force .\web-java\src\main\resources\* .\web-java\build\classes\
javac --release 21 -Xlint:all -Werror -encoding UTF-8 -cp .\web-java\build\classes -d .\web-java\build\test-classes (Get-ChildItem .\web-java\src\test\java -Recurse -Filter *.java).FullName
java -cp ".\web-java\build\classes;.\web-java\build\test-classes" com.rodrigosambade.formasverbais.web.WebJavaTestSuite
java -cp .\web-java\build\classes com.rodrigosambade.formasverbais.web.Main
```
