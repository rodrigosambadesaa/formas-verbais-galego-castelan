# Buscador ES-GL con backend Rust

Interfaz web server-side (SSR) y API JSON de solo lectura construida en **Rust puro** (edición 2021, solo biblioteca estándar, **cero crates externos** y `#![forbid(unsafe_code)]`), con funcionalidad equivalente al resto de clientes del repositorio, selección **top-K (`O(N log K)`)** sobre claves normalizadas precalculadas y endurecimiento conforme a **OWASP Top 10**.

## Endpoints

- `GET /`: interfaz web HTML renderizada en servidor (búsqueda de pares y formas, filtros por tiempo y persona, ordenación y paginación acotada a 300 elementos).
- `GET /styles.css`: hoja de estilos incrustada en el binario en compilación (`include_bytes!`, sin lectura de disco por ruta de usuario).
- `GET /api/alignments`: consulta JSON de solo lectura con los mismos filtros (`pairSearch`, `alignmentSearch`, `tense`, `person`, `selectedPair`, `limit`).
- `GET /health`: estado de salud del servicio y recuento del corpus cargado.

## Controles de seguridad (OWASP Top 10)

| Categoría OWASP | Medidas implementadas |
| --- | --- |
| **A01 Broken Access Control** | Lista blanca estricta de rutas (`/`, `/index.html`, `/styles.css`, `/api/alignments`, `/health`) y métodos (`GET`, `HEAD`); rechazo de path traversal (`..`, `%2e`, `%2f`, `%5c`, `\0`); contenedor no-root (`10001`), `read_only: true`, `cap_drop: [ALL]` y `no-new-privileges:true`. |
| **A02 Cryptographic Failures** | Sin secretos hardcodeados ni exposición de datos sensibles; HSTS automático tras proxy HTTPS (`X-Forwarded-Proto: https` o `ENABLE_HSTS=true`); `Cache-Control: no-store` en HTML y JSON. |
| **A03 Injection** | Escapado estricto HTML (`& < > " ' /`), URL y JSON (`< > &` escapados); validación por longitud y listas blancas; cero SQL, cero llamadas a shell; sanitización CRLF en logs. |
| **A04 Insecure Design** | Dataset inmutable compartido mediante `Arc`; top-K `O(N log K)` acotado a 300 resultados; `RateLimiter` por IP con memoria acotada (`429` + `Retry-After`); pool de hilos acotado (16 workers + cola de 128); timeouts de lectura/escritura, límite de cabeceras de 8 KiB (`431`), URI de 2048 bytes (`414`) y rechazo de cuerpos en `GET/HEAD` (`413`). |
| **A05 Security Misconfiguration** | Cabeceras de seguridad en **todas** las respuestas (incluidos errores): `CSP` (`script-src 'none'`, `frame-ancestors 'none'`), `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Permissions-Policy`, `CORP`, `COOP`, `X-Permitted-Cross-Domain-Policies: none`; `Connection: close`, sin cabecera `Server` ni fugas de trazas. |
| **A06 Vulnerable and Outdated Components** | **Cero dependencias externas** (`[dependencies]` vacío) y `#![forbid(unsafe_code)]`; imagen runtime mínima `alpine:latest` con `apk upgrade --no-cache`. |
| **A07 Identification and Authentication Failures** | Servicio público de solo lectura y sin estado: no emite cookies de sesión ni usa credenciales por defecto. |
| **A08 Software and Data Integrity Failures** | Validación de rutas canónicas (`fs::canonicalize`) dentro del directorio de corpus permitido y límite de tamaño (128 MiB); sin deserialización de datos no confiables; build multi-stage offline con puerta obligatoria de `cargo test` y `-D warnings`. |
| **A09 Security Logging and Monitoring Failures** | Logs estructurados en JSON con `securityEvent` sanitizados frente a log forging + `/health` y `HEALTHCHECK` nativo (`--healthcheck`). |
| **A10 Server-Side Request Forgery (SSRF)** | El servidor no realiza conexiones salientes de red ni acepta URLs o rutas de archivo controladas por el usuario. |

## Ejecución con Docker

```powershell
docker compose up --build web-rust
```

Disponible en `http://localhost:28185`.

## Ejecución y pruebas en local (con Rust instalado)

```powershell
cd .\web-rust
cargo test
cargo run --release
```
