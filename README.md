# Relacion Formas Verbais Galego-Castelan

Script y clientes visuales para generar y explorar un corpus alineado de formas verbales entre castellano (ES) y gallego (GL), incluyendo tiempos simples y compuestos.

## Contexto del proyecto

Este repositorio nace como un proyecto de desarrollo personal, investigación independiente y autoaprendizaje en el ámbito de las tecnologías del lenguaje. Su objetivo es explorar la alineación morfológica verbal y poner en práctica arquitecturas web modernas mediante el despliegue de seis interfaces independientes con funcionalidad equivalente.

Este repositorio incluye seis interfaces web para consultar el corpus:

- `web-angular/`: cliente Angular.
- `flutter_app/`: cliente Flutter con salida web dockerizada.
- `web-php/`: implementación en PHP puro.
- `web-laravel/`: implementación en Laravel.
- `web-java/`: implementación con backend en Java 21 puro (cero dependencias externas, endurecido OWASP Top 10).
- `web-rust/`: implementación con backend en Rust puro (cero dependencias externas, `#![forbid(unsafe_code)]`, endurecido OWASP Top 10).

## Qué hace el proyecto

- Lee pares de infinitivos ES-GL desde un TSV o desde un diccionario bilingüe de Apertium.
- Conjuga cada verbo en ES y GL mediante LinguaKit.
- Alinea las formas por tiempo y persona.
- Genera un fichero TXT final listo para explotación lingüística.
- Permite navegar el corpus desde seis stacks web distintos con una funcionalidad equivalente.

## Requisitos del generador

- Python 3.10+
- Perl (recomendado Strawberry Perl en Windows)
- Git

## Instalación rápida (Windows)

```powershell
git clone https://github.com/rodrigosambadesaa/formas-verbais-galego-castelan.git
cd .\formas-verbais-galego-castelan
git clone https://github.com/citiususc/Linguakit.git
git clone https://github.com/apertium/apertium-spa-glg.git
```

Instala los módulos Perl necesarios:

```powershell
cpanm PerlIO::gzip LWP::UserAgent HTTP::Request::Common LWP::Protocol::https
```

## Generación del corpus

### 1) Modo TSV (pares propios)

Entrada esperada: `verbos-es-gl.txt` con formato:

```text
verbo_es<TAB>verbo_gl<TAB>V
```

Ejecución:

```powershell
python .\corpus_verbal.py `
  --input .\verbos-es-gl.txt `
  --output .\formas_verbais_es_gl.txt `
  --log .\formas_verbais_es_gl.log `
  --linguakit .\Linguakit\linguakit.bat
```

### 2) Modo completo (Apertium)

```powershell
python .\corpus_verbal.py `
  --pair-source apertium `
  --apertium-dix .\apertium-spa-glg\apertium-spa-glg.spa-glg.dix `
  --export-pairs .\verbos-es-gl-completo.txt `
  --output .\formas_verbais_es_gl_completo.txt `
  --log .\formas_verbais_es_gl_completo.log `
  --linguakit .\Linguakit\linguakit.bat `
  --conj-timeout 8 `
  --workers 12
```

Cada alineación se escribe como un TSV de seis columnas: forma ES, forma GL, tiempo, persona,
infinitivo ES e infinitivo GL. Las dos últimas columnas mantienen la pertenencia de cada forma a
su par incluso si dos verbos comparten una conjugación idéntica. Los clientes siguen aceptando
los corpus antiguos de cuatro columnas.

## Interfaces disponibles

### Angular

`web-angular/` ofrece:

- búsqueda global por infinitivos y formas conjugadas,
- filtros por tiempo y persona,
- ordenación de pares y tabla,
- diseño responsive.

Local:

```powershell
cd .\web-angular
npm install
npm start
```

Disponible en `http://localhost:4200`.

Docker:

```powershell
docker compose up --build web-angular
```

Disponible en `http://localhost:28180`.

### Flutter

`flutter_app/` replica la consulta del corpus en Flutter.

Preparación local:

```powershell
cd .\flutter_app
flutter create .
powershell -ExecutionPolicy Bypass -File .\tool\sync_assets.ps1
flutter pub get
flutter run
```

Docker:

```powershell
docker compose up --build web-flutter
```

Disponible en `http://localhost:28181`.

### PHP puro

`web-php/` implementa la misma experiencia sin framework frontend y con renderizado server-side.

Local:

```powershell
cd .\web-php
php -S localhost:8082 -t public
```

Disponible en `http://localhost:8082`.

Docker:

```powershell
docker compose up --build web-php
```

Disponible en `http://localhost:28182`.

### Laravel

`web-laravel/` ofrece la misma funcionalidad montada sobre Laravel.

Local:

```powershell
cd .\web-laravel
php artisan serve --host=127.0.0.1 --port=8083
```

Disponible en `http://127.0.0.1:8083`.

Docker:

```powershell
docker compose up --build web-laravel
```

Disponible en `http://localhost:28183`.

### Java 21 (OWASP Top 10)

`web-java/` implementa la consulta server-side y una API JSON de solo lectura (`/api/alignments`, `/health`) con Java 21 puro, sin dependencias de terceros, contenedor `read_only` no-root, mitigación Java4Shell y endurecimiento completo frente a OWASP Top 10.

Docker:

```powershell
docker compose up --build web-java
```

Disponible en `http://localhost:28184`.

### Rust (OWASP Top 10)

`web-rust/` ofrece la misma interfaz SSR y API JSON (`/api/alignments`, `/health`) en Rust puro sin dependencias externas (`#![forbid(unsafe_code)]`), con búsqueda/ordenación top-K (`O(N log K)`), imagen Alpine mínima no-root `read_only` y endurecimiento completo frente a OWASP Top 10.

Docker:

```powershell
docker compose up --build web-rust
```

Disponible en `http://localhost:28185`.

## Docker Compose completo

El `docker-compose.yml` de la raíz levanta las seis interfaces:

- `web-angular` en `http://localhost:28180`
- `web-flutter` en `http://localhost:28181`
- `web-php` en `http://localhost:28182`
- `web-laravel` en `http://localhost:28183`
- `web-java` en `http://localhost:28184`
- `web-rust` en `http://localhost:28185`

Para arrancarlas juntas:

```powershell
docker compose up --build
```

Para ver estado:

```powershell
docker compose ps
```

Para parar y limpiar contenedores:

```powershell
docker compose down
```

## Datos que usan las interfaces

Las seis interfaces consumen estos TSV:

- `verbos_relacionados.tsv`: listado de pares ES-GL.
- `alineaciones_completas.tsv`: formas alineadas por tiempo y persona.

Angular los lee desde `web-angular/src/assets/data/`.
Flutter los sincroniza a `flutter_app/assets/data/` mediante `tool/sync_assets.ps1`.
PHP puro, Laravel, Java y Rust los leen desde el repositorio en desarrollo local y los copian dentro de la imagen cuando se construyen en Docker.

## Verificación

### Benchmark de rendimiento

El benchmark reproducible de las dos lógicas de alineamiento está documentado
en [BENCHMARK_FORMAS_VERBAIS.md](BENCHMARK_FORMAS_VERBAIS.md). Ejecuta cinco
iteraciones por variante y mide tiempo, CPU y pico de memoria:

```bash
python3 benchmark_formas_verbais.py --iterations 5
```

En la carga incluida, `corpus_verbal.py` fue más rápido y consumió menos CPU,
mientras que la lógica original utilizó menos memoria. Las variantes no
generan exactamente el mismo número de filas, por lo que el informe separa
rendimiento de corrección y equivalencia lingüística.

El generador y el cliente Angular incluyen pruebas de regresión para el formato del corpus y sus
filtros. Puedes ejecutar las comprobaciones principales con:

```powershell
python -m unittest discover -s tests
cd .\web-angular
npm test -- --watch=false
npm run build
```

## Qué se sube a GitHub

Este repositorio está preparado para subir:

- código fuente del proyecto,
- documentación,
- clientes Angular, Flutter, PHP puro, Laravel, Java 21 y Rust.

Y no sube:

- repositorios externos clonados (`Linguakit/`, `apertium-spa-glg/`),
- salidas generadas (`formas_verbais_*.txt`, `*.log`),
- copias duplicadas locales del dataset en `flutter_app/assets/data/`,
- dependencias generadas como `node_modules/` o `vendor/`,
- cachés locales y ficheros temporales.

## Atribución de fuentes

Este proyecto usa recursos de terceros de acceso abierto. Consulta [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) para detalle de autoría, licencias y enlaces oficiales de LinguaKit y Apertium.

## Nota de licencia

Antes de distribuir salidas generadas a gran escala, revisa y cumple las licencias de los recursos externos empleados, ya que este repositorio no los contiene de forma directa.

