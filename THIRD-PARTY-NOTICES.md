# Third-party notices

Listing Guard ([LICENSE](LICENSE)) is proprietary. It uses third-party libraries, models, fonts and data that keep their own
licenses. This file lists them and flags what needs care before the software is handed to anyone (ADR-091).

How it was made, on 2026-12-07 (rerun before each release that changes a dependency):

- **Maven** (Java modules): `./mvnw -Dskip.web=true org.codehaus.mojo:license-maven-plugin:2.7.1:aggregate-download-licenses
  -Dlicense.excludedScopes=test`. It reads the license names that each dependency declares in its POM, transitive ones included,
  test scope excluded: 145 third-party artifacts. A declared name is the library's own statement; nobody here has read each
  license text.
- **npm** (`web/`, the bundled React shell): `npx license-checker --production --summary` after `npm ci`. `mcp-server/` is a Java
  module and has no npm dependencies.
- **Python** (`ai-sidecar/`, optional): the 80 pinned packages of `requirements.lock`, each looked up in the metadata of PyPI
  for the pinned version.
- Versions are those of the lock files and POMs of this commit. Where a package offers a choice of licenses ("A OR B"), the
  line shows the choice; the Author takes the permissive one named in the "Action" column.

## Flags: licenses that need attention when distributing

None of the libraries is under a strong copyleft license **that applies to Listing Guard's own code as it is used today**
(each is used unmodified, as a separate library or program). The following still need a decision or a notice:

| Component | License | Where | Why it matters | Action |
| --- | --- | --- | --- | --- |
| `ch.qos.logback:logback-classic`, `logback-core` | EPL-2.0 **or** LGPL-2.1 | API, MCP server (Java) | Dual license; LGPL would ask for relinking rights | Use it under EPL-2.0 (weak, file-level copyleft: keep the notice, publish changes to Logback's own files if any) |
| `jakarta.annotation-api`, `jakarta.transaction-api`, `jakarta.mail-api`, `angus-mail` | EPL-2.0 **or** GPL-2.0 with Classpath Exception (mail: also EDL-1.0) | API (Java) | GPL-family option | Use under EPL-2.0 or the Classpath Exception; no change to Listing Guard's license |
| `jakarta.persistence-api`, `org.aspectj:aspectjweaver` | EPL-2.0 (persistence: or EDL-1.0) | API (Java) | File-level copyleft | Keep notices; do not modify these libraries |
| `crc32c` 2.9.post0 | LGPL-2.1-or-later | `ai-sidecar` (Python, transitive of PaddleOCR / `bce-python-sdk`) | LGPL: the receiver must be able to replace the library | Imported as a separate package, replaceable with `pip`; keep it replaceable. Review before shipping the sidecar image outside the Author's own hosting |
| `python-bidi` 0.6.12 | LGPL (per PyPI classifier) | `ai-sidecar` (Python, transitive of PaddleOCR) | Same as above | Same as above |
| `certifi` 2026.11.20, `tqdm` 4.70.1 (MPL-2.0 AND MIT) | MPL-2.0 | `ai-sidecar` (Python) | File-level copyleft | Keep notices; do not modify these packages |
| `opencv-contrib-python` 4.10.0.84 | Apache-2.0 (the wheel also bundles native libraries) | `ai-sidecar` (Python) | The pip wheels bundle FFmpeg and, on some builds, Qt, which are LGPL, not stated in the PyPI metadata | **To verify** from the wheel's own `LICENSE-3RD-PARTY.txt` before shipping the image outside the Author's hosting; a headless build avoids Qt |
| `axe-core` 4.14.1, `lightningcss` 1.33.0 | MPL-2.0 | `web/` dev dependencies only (accessibility tests, CSS build) | File-level copyleft; not in the JAR or the served bundle | None for the product; do not copy their code into it |
| `argparse` 2.0.1 | Python-2.0 | `web/` dev dependency only | Permissive | None |
| `ujson` 6.1.0 | BSD-3-Clause AND TCL | `ai-sidecar` (Python) | Includes TCL-licensed parts (permissive) | Keep notice |
| `pypdfium2` 5.15.2 | BSD-3-Clause and Apache-2.0, "dependency licenses" | `ai-sidecar` (Python) | Bundles PDFium and its own dependencies | Keep notices |
| `pillow` 13.0.0 | MIT-CMU | `ai-sidecar` (Python) | Permissive | Keep notice |
| `regex` 2026.12.2 | Apache-2.0 AND CNRI-Python | `ai-sidecar` (Python) | Permissive | Keep notice |

No GPL-only or AGPL-only dependency was found in the Maven, npm (production) or Python lists. **`torch` 2.9.1 (CPU build) is
BSD-3-Clause, but its wheel bundles other native libraries; the same verification as for OpenCV applies.**

## Maven (Java modules)

Summary by license (the full list is below):

| License | Artifacts | Examples |
| --- | --- | --- |
| Apache-2.0 | 113 | (see below) |
| MIT | 12 | io.modelcontextprotocol.sdk:mcp-core, io.modelcontextprotocol.sdk:mcp-json-jackson2, org.checkerframework:checker-qual, org.duckdb:duckdb_jdbc, org.jsoup:jsoup, org.slf4j:jul-to-slf4j, org.slf4j:slf4j-api, org.slf4j:slf4j-nop, org.webjars.npm:alpinejs, org.webjars.npm:vue__reactivity, org.webjars.npm:vue__shared, org.webjars:webjars-locator-lite |
| EDL-1.0 (BSD-3-Clause) | 7 | com.sun.istack:istack-commons-runtime, jakarta.activation:jakarta.activation-api, jakarta.xml.bind:jakarta.xml.bind-api, org.eclipse.angus:angus-activation, org.glassfish.jaxb:jaxb-core, org.glassfish.jaxb:jaxb-runtime, org.glassfish.jaxb:txw2 |
| EPL-2.0 OR LGPL-2.1 | 2 | ch.qos.logback:logback-classic, ch.qos.logback:logback-core |
| EPL-2.0 OR GPL-2.0-with-Classpath-Exception | 2 | jakarta.annotation:jakarta.annotation-api, jakarta.transaction:jakarta.transaction-api |
| EPL-2.0 OR GPL-2.0-with-Classpath-Exception OR EDL-1.0 | 2 | jakarta.mail:jakarta.mail-api, org.eclipse.angus:angus-mail |
| BSD (name as in POM: BSD License) | 1 | com.github.virtuald:curvesapi |
| EPL-2.0 OR EDL-1.0 | 1 | jakarta.persistence:jakarta.persistence-api |
| BSD-3-Clause | 1 | org.antlr:antlr4-runtime |
| EPL-2.0 | 1 | org.aspectj:aspectjweaver |
| BSD-2-Clause | 1 | org.postgresql:postgresql |
| MIT-0 | 1 | org.reactivestreams:reactive-streams |
| 0BSD | 1 | org.webjars.npm:htmx.org |

Where each is used: Spring Boot, Spring Framework, Jackson, Flyway, Apache POI, Tomcat, Hibernate Validator, Micrometer and
Thymeleaf are in the API; `org.duckdb:duckdb_jdbc` (MIT) only in the `hf-convert` job jar; `io.modelcontextprotocol.sdk` only
in the MCP server; `org.postgresql:postgresql` (BSD-2-Clause) in the API; the `org.webjars` JavaScript libraries (Alpine.js,
htmx, Vue reactivity) in the API's Console.

Full list, grouped by license:

**0BSD** (1)

org.webjars.npm:htmx.org

**Apache-2.0** (113)

com.ethlo.time:itu, com.fasterxml.jackson.core:jackson-annotations, com.fasterxml.jackson.core:jackson-core, com.fasterxml.jackson.core:jackson-databind, com.fasterxml.jackson.dataformat:jackson-dataformat-csv, com.fasterxml.jackson.dataformat:jackson-dataformat-yaml, com.fasterxml.jackson.datatype:jackson-datatype-jdk8, com.fasterxml.jackson.datatype:jackson-datatype-jsr310, com.fasterxml.jackson.module:jackson-module-parameter-names, com.fasterxml:classmate, com.networknt:json-schema-validator, com.zaxxer:HikariCP, com.zaxxer:SparseBitSet, commons-codec:commons-codec, commons-io:commons-io, commons-logging:commons-logging, io.micrometer:micrometer-commons, io.micrometer:micrometer-observation, io.projectreactor:reactor-core, io.swagger.core.v3:swagger-annotations-jakarta, io.swagger.core.v3:swagger-core-jakarta, io.swagger.core.v3:swagger-models-jakarta, jakarta.inject:jakarta.inject-api, jakarta.validation:jakarta.validation-api, net.bytebuddy:byte-buddy, org.apache.commons:commons-collections4, org.apache.commons:commons-compress, org.apache.commons:commons-lang3, org.apache.commons:commons-math3, org.apache.logging.log4j:log4j-api, org.apache.logging.log4j:log4j-to-slf4j, org.apache.pdfbox:fontbox, org.apache.pdfbox:pdfbox, org.apache.pdfbox:pdfbox-io, org.apache.poi:poi, org.apache.poi:poi-ooxml, org.apache.poi:poi-ooxml-lite, org.apache.tomcat.embed:tomcat-embed-core, org.apache.tomcat.embed:tomcat-embed-el, org.apache.tomcat.embed:tomcat-embed-websocket, org.apache.tomcat:tomcat-annotations-api, org.apache.xmlbeans:xmlbeans, org.attoparser:attoparser, org.flywaydb:flyway-core, org.flywaydb:flyway-database-postgresql, org.hibernate.models:hibernate-models, org.hibernate.orm:hibernate-core, org.hibernate.validator:hibernate-validator, org.jboss.logging:jboss-logging, org.jspecify:jspecify, org.springdoc:springdoc-openapi-starter-common, org.springdoc:springdoc-openapi-starter-webmvc-api, org.springdoc:springdoc-openapi-starter-webmvc-ui, org.springframework.boot:spring-boot, org.springframework.boot:spring-boot-autoconfigure, org.springframework.boot:spring-boot-data-commons, org.springframework.boot:spring-boot-data-jpa, org.springframework.boot:spring-boot-flyway, org.springframework.boot:spring-boot-hibernate, org.springframework.boot:spring-boot-http-converter, org.springframework.boot:spring-boot-jackson, org.springframework.boot:spring-boot-jackson2, org.springframework.boot:spring-boot-jdbc, org.springframework.boot:spring-boot-jpa, org.springframework.boot:spring-boot-mail, org.springframework.boot:spring-boot-persistence, org.springframework.boot:spring-boot-security, org.springframework.boot:spring-boot-servlet, org.springframework.boot:spring-boot-sql, org.springframework.boot:spring-boot-starter, org.springframework.boot:spring-boot-starter-data-jpa, org.springframework.boot:spring-boot-starter-flyway, org.springframework.boot:spring-boot-starter-jackson, org.springframework.boot:spring-boot-starter-jdbc, org.springframework.boot:spring-boot-starter-logging, org.springframework.boot:spring-boot-starter-mail, org.springframework.boot:spring-boot-starter-security, org.springframework.boot:spring-boot-starter-thymeleaf, org.springframework.boot:spring-boot-starter-tomcat, org.springframework.boot:spring-boot-starter-tomcat-runtime, org.springframework.boot:spring-boot-starter-validation, org.springframework.boot:spring-boot-starter-webmvc, org.springframework.boot:spring-boot-thymeleaf, org.springframework.boot:spring-boot-tomcat, org.springframework.boot:spring-boot-transaction, org.springframework.boot:spring-boot-validation, org.springframework.boot:spring-boot-web-server, org.springframework.boot:spring-boot-webmvc, org.springframework.data:spring-data-commons, org.springframework.data:spring-data-jpa, org.springframework.security:spring-security-config, org.springframework.security:spring-security-core, org.springframework.security:spring-security-crypto, org.springframework.security:spring-security-web, org.springframework:spring-aop, org.springframework:spring-aspects, org.springframework:spring-beans, org.springframework:spring-context, org.springframework:spring-context-support, org.springframework:spring-core, org.springframework:spring-expression, org.springframework:spring-jdbc, org.springframework:spring-orm, org.springframework:spring-tx, org.springframework:spring-web, org.springframework:spring-webmvc, org.thymeleaf:thymeleaf, org.thymeleaf:thymeleaf-spring6, org.unbescape:unbescape, org.webjars:swagger-ui, org.yaml:snakeyaml, tools.jackson.core:jackson-core, tools.jackson.core:jackson-databind

**BSD (name as in POM: BSD License)** (1)

com.github.virtuald:curvesapi

**BSD-2-Clause** (1)

org.postgresql:postgresql

**BSD-3-Clause** (1)

org.antlr:antlr4-runtime

**EDL-1.0 (BSD-3-Clause)** (7)

com.sun.istack:istack-commons-runtime, jakarta.activation:jakarta.activation-api, jakarta.xml.bind:jakarta.xml.bind-api, org.eclipse.angus:angus-activation, org.glassfish.jaxb:jaxb-core, org.glassfish.jaxb:jaxb-runtime, org.glassfish.jaxb:txw2

**EPL-2.0** (1)

org.aspectj:aspectjweaver

**EPL-2.0 OR EDL-1.0** (1)

jakarta.persistence:jakarta.persistence-api

**EPL-2.0 OR GPL-2.0-with-Classpath-Exception** (2)

jakarta.annotation:jakarta.annotation-api, jakarta.transaction:jakarta.transaction-api

**EPL-2.0 OR GPL-2.0-with-Classpath-Exception OR EDL-1.0** (2)

jakarta.mail:jakarta.mail-api, org.eclipse.angus:angus-mail

**EPL-2.0 OR LGPL-2.1** (2)

ch.qos.logback:logback-classic, ch.qos.logback:logback-core

**MIT** (12)

io.modelcontextprotocol.sdk:mcp-core, io.modelcontextprotocol.sdk:mcp-json-jackson2, org.checkerframework:checker-qual, org.duckdb:duckdb_jdbc, org.jsoup:jsoup, org.slf4j:jul-to-slf4j, org.slf4j:slf4j-api, org.slf4j:slf4j-nop, org.webjars.npm:alpinejs, org.webjars.npm:vue__reactivity, org.webjars.npm:vue__shared, org.webjars:webjars-locator-lite

**MIT-0** (1)

org.reactivestreams:reactive-streams

## npm: `web/` (React shell bundled into the API JAR)

Production dependencies (30, transitive included): MIT 19, Apache-2.0 8, ISC 1 (`lucide-react`), 0BSD 1 (`tslib`), plus the
project itself (`UNLICENSED`).

- **Apache-2.0:** `@internationalized/date`, `@internationalized/number`, `@internationalized/string`, `@react-types/shared`,
  `@swc/helpers`, `react-aria-components`, `react-aria`, `react-stately`.
- **MIT:** `@tanstack/react-query`, `@tanstack/query-core`, `@tanstack/react-store`, `@tanstack/store`, `@tanstack/react-table`,
  `@tanstack/table-core`, `@types/react`, `aria-hidden`, `client-only`, `clsx`, `cookie`, `csstype`, `react`, `react-dom`,
  `react-router`, `scheduler`, `set-cookie-parser`, `tailwindcss`, `use-sync-external-store`.
- Development dependencies (not shipped): MIT 219, Apache-2.0 30, ISC 13, BSD-2-Clause 8, BSD-3-Clause 3, BlueOak-1.0.0 3,
  MPL-2.0 3 (`axe-core`, `lightningcss`, and its Windows binary), 0BSD 2, MIT-0 1, Python-2.0 1, `(MIT OR CC0-1.0)` 1.

## Python: `ai-sidecar/` (optional)

Direct dependencies in `requirements.in`: `fastapi` (MIT), `uvicorn` (BSD-3-Clause), `python-multipart` (Apache-2.0),
`paddlepaddle` (Apache-2.0), `paddleocr` (Apache-2.0), `torch` (BSD-3-Clause), `sentence-transformers` (Apache-2.0),
`transformers` (Apache-2.0). The 80 packages of `requirements.lock` by license, as PyPI states them:

- **BSD-3-Clause** (25): click 8.5.1, cloudpickle 3.1.3, fsspec 2026.9.0, httpcore 1.0.9, httpx 0.29.0, idna 3.20, jinja2 3.1.6, joblib 1.6.0, markupsafe 3.0.4, mpmath 1.3.0, networkx 3.7, pandas 3.1.2, prettytable 3.19.0, protobuf 7.36.2, psutil 7.2.2, pycparser 3.12, python-dateutil 4.0.0, scikit-learn 1.9.1, scipy 1.18.1, shapely 2.2.0, starlette 0.52.1, sympy 1.14.0, threadpoolctl 3.8.0, torch 2.9.1+cpu, uvicorn 0.39.0
- **MIT** (22): annotated-doc 0.0.7, annotated-types 0.8.0, anyio 4.16.0, charset-normalizer 3.5.3, colorlog 6.12.0, fastapi 0.128.8, filelock 4.3.2, future 1.0.0, h11 0.16.0, imagesize 2.0.1, narwhals 2.30.0, py-cpuinfo 9.0.0, pyclipper 1.4.0, pydantic 2.14.4, pydantic-core 2.50.5, pyyaml 6.0.2, ruamel-yaml 0.19.1, setuptools 84.2.1, six 1.17.0, typing-inspection 0.4.5, urllib3 2.8.0, wcwidth 0.9.5
- **Apache-2.0** (18): aistudio-sdk 0.3.9, bce-python-sdk 0.9.79, hf-xet 1.8.0, huggingface-hub 0.36.2, modelscope 1.40.3, modelscope-hub 0.7.2, opencv-contrib-python 4.10.0.84, paddleocr 3.3.3, paddlepaddle 3.2.2, paddlex 3.3.13, pypdfium2 5.15.2, python-multipart 0.0.20, requests 2.34.2, safetensors 0.8.0, sentence-transformers 5.1.2, tokenizers 0.22.2, transformers 4.57.6, tzdata 2026.6
- **Mozilla Public License 2.0 (MPL 2.0)** (1): certifi 2026.11.20
- **MIT-0** (1): cffi 2.1.1
- **0BSD** (1): chardet 7.7.0
- **GNU Lesser General Public License v2 or later (LGPLv2+)** (1): crc32c 2.9.post0
- **Apache-2.0 OR BSD-3-Clause** (1): cryptography 51.0.0
- **BSD-3-Clause AND 0BSD AND MIT AND Zlib AND CC0-1.0** (1): numpy 2.5.5
- **OSI Approved (PyPI gives no name; the project states MIT)** (1): opt-einsum 3.3.0
- **Apache-2.0 OR BSD-2-Clause** (1): packaging 26.4
- **MIT-CMU** (1): pillow 13.0.0
- **BSD-2-Clause AND Unlicense AND MIT** (1): pycryptodome 4.7.0
- **GNU Library or Lesser General Public License (LGPL)** (1): python-bidi 0.6.12
- **Apache-2.0 AND CNRI-Python** (1): regex 2026.12.2
- **MPL-2.0 AND MIT** (1): tqdm 4.70.1
- **PSF-2.0** (1): typing-extensions 4.16.0
- **BSD-3-Clause AND TCL** (1): ujson 6.1.0

Models the sidecar image downloads at build time, pinned to a Hugging Face commit ([ai-sidecar/README.md](ai-sidecar/README.md)):
`sentence-transformers/all-MiniLM-L6-v2`, `PaddlePaddle/PP-OCRv5_mobile_det` and `PaddlePaddle/en_PP-OCRv5_mobile_rec`, all
Apache-2.0 as their model pages state (read 2026-12-03). They are not stored in this repository.

## Fonts and design assets

- **Be Vietnam Pro** (Console and `/app`): SIL Open Font License 1.1, files and license in `docs/design/fonts/`. The OFL allows
  bundling with software that is sold; the font may not be sold by itself, and the name rule applies to modified fonts.
- **Inter** 4.001 and **Roboto Slab** 2.002 (the preview of a listing, ADR-121): SIL Open Font License 1.1 and Apache License 2.0, as
  the files themselves state. Latin subsets, taken from the Product Preview Studio; files and licenses in
  `api/src/main/resources/static/brand/fonts/`.
- Decorative fonts of the OCR measurement set (Anton, Bangers, Lobster, Pacifico: OFL; Permanent Marker: Apache-2.0) are **not**
  committed; they are fetched on the measuring machine (`eval/ocr/README.md`).
- The Listing Guard logo and design pack in `docs/design/` are the Author's own work.

## Data

| Data | Terms | Notes |
| --- | --- | --- |
| **USPTO trademark data** (bulk files, ODP) | US government work, public domain | The repository holds none; an operator downloads it into `catalogs/raw/` (not committed). The ODP API needs the operator's own key and has its own terms of use (`docs/trademark-odp-key.md`). |
| **Hugging Face dataset `illeatmyhat/uspto-trademarks`** (used by `hf-convert` to build the catalog) | The dataset card states `license: other`, `license_name: us-government-work` ("United States government work, public domain"), as recorded in `docs/deploy-vps.md` on 2026-12 | A third party's rebuild of USPTO bulk XML. **Nobody has verified the card's claim.** Recheck the card at the pinned revision before every load, and record the license in the catalog manifest. Not stored in this repository. |
| **SCOWL** word list 2020.12.07 (common-word noise reduction, ADR-082; sound-alike filter, ADR-095 Step 4) | MIT-style, with its own `.COPYRIGHT` | Redistributing the list requires its copyright notice. `trademark-scanner/src/main/resources/matching/common-words-sco-s60-v1.txt` is committed with `common-words-sco-s60-v1.COPYRIGHT`; it is built by `scripts/build-soundalike-common-words.py` (size 60, lower-case entries only, famous marks subtracted). The older noise-reduction list is not committed and is built by `scripts/build-common-words.py`. |
| **FrequencyWords** (`en_50k.txt`, only if used for the optional distinctiveness word list) | **CC BY-SA 3.0** for the content, MIT for the code | **Share-alike:** a derived word list must be shared under the same license and attributed. Keep any derived list out of the product's distributed files, or isolate it as a separately licensed data file. See `docs/catalog-activation-runbook.md`. |
| **Marketplace policies** (`policies/raw/`) | Copyright of the marketplaces (Amazon, Etsy) | **Not committed** (`.gitignore`); only `policies/manifest.yaml` is. The retrieval corpus is built on the operator's own machine. |
| `catalogs/demo/` | Synthetic data with no third-party source | For tests and demonstrations only. |

Trademarks named in this repository (Amazon, Etsy, USPTO, Hugging Face, Cloudflare and others) belong to their owners and are
used only to say what the software works with.
