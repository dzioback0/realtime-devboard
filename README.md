# realtime-devboard

Realiojo laiko bendradarbiavimo lenta programinės įrangos kūrimo komandoms su vykdomais kodo blokais
ir izoliuota vykdymo konsole. Tai SaaS sistema: kiekvienas naudotojas turi savo darbo erdvę (tenant),
erdvės planas (FREE / PRO) lemia vykdymo ribas, o kiti žmonės prisijungia kaip svečiai su kvietimo kodu.

Lentoje kuriami tekstai, figūros (stačiakampis, apskritimas su užrašu), rodyklės ir **Java** bei
**Python** kodo blokai su sintaksės spalvomis. Kodo bloką galima paleisti: kodas tikrinamas ir
vykdomas **atskirame, apribotame Docker konteineryje**, o rezultatas rodomas bloko Execution Console
visiems tos lentos žiūrovams realiu laiku.

## Būtinos programos

| Programa | Kam | Patikrinta versija |
|---|---|---|
| Git | projekto parsisiuntimas ir atnaujinimas | — |
| Docker Desktop (Windows: WSL 2) arba Docker Engine + Compose v2 | paleidimas, izoliuotas vykdymas, PostgreSQL | Docker Desktop (WSL 2), Engine 29.9.3, cgroup v2 |
| JDK 21+ | tik kūrimui ir testams | JDK 26.0.1 (kodas kompiliuojamas `release 21`) |
| Node.js + npm | tik kliento kūrimui ir naršyklės testui | Node 24, npm 11 |
| Google Chrome | tik naršyklės E2E testui | įdiegta versija (Selenium Manager parenka tvarkyklę) |

Paleisti sistemą užtenka **Git ir Docker**. Spring Boot 4.1.2, Java 21, PostgreSQL 17, TypeScript.

## 1. Projekto parsisiuntimas

```bash
git clone https://github.com/dzioback0/realtime-devboard.git
cd realtime-devboard
```

Vėliau naujausius pakeitimus parsisiųskite su `git pull` ir paleiskite iš naujo su `docker compose up --build`.

## 2. Paleidimas (Docker Compose)

Komandas vykdykite projekto aplanke:

```bash
cp .env.example .env        # Windows PowerShell: copy .env.example .env
                            # .env faile pakeiskite POSTGRES_PASSWORD (.env necommitinamas)
docker compose up --build
```

Programa: <http://localhost:8080>. Pirmas paleidimas parsiunčia `postgres:17-alpine`, abu vykdymo
atvaizdus (`eclipse-temurin:21-jdk` ir `python:3.13-slim`) ir sukompiliuoja aplikaciją.

**Po atnaujinimo, kuris keičia duomenų bazės schemą** (nauji stulpeliai, demo duomenys), paleiskite su
tuščia DB: `docker compose down -v`, tada `docker compose up --build`.

**Keli kompiuteriai.** Kiekvienas `docker compose up` sukuria **atskirą** duomenų bazę. Kad keli žmonės
dirbtų toje pačioje lentoje, sistemą paleiskite viename kompiuteryje, o kiti tegul atsidaro
`http://<to-kompiuterio-IP>:8080` tame pačiame tinkle.

### Demonstracinės paskyros

Sukuriamos tik tuščioje duomenų bazėje. Slaptažodis yra `DEMO_PASSWORD_PREFIX` (numatytasis `demopass`)
+ vartotojo vardas. Jei priešdėlis nenustatytas, demo paskyros nekuriamos.

| Naudotojas | Slaptažodis | Rolė | Darbo erdvė (planas) | Mato lentas |
|---|---|---|---|---|
| `alice` | `demopassalice` | OWNER | alice workspace (PRO) | Alpha board, Alpha internal |
| `carol` | `demopasscarol` | GUEST | alice workspace | tik Alpha board (rodoma svečiams) |
| `bob` | `demopassbob` | OWNER | bob workspace (FREE) | Beta secret board |

Darbo erdvės pavadintos taip pat, kaip po registracijos (`<vardas> workspace`).

### Demonstracijos scenarijai

1. **Realus laikas.** `alice` vienoje naršyklėje, `carol` kitoje (arba inkognito lange). Alice paspaudžia
   **Run** ant Hello bloko, ir abi mato `SUCCESS` bei `Hello`. Alice prideda ar tempia elementą, carol jį
   mato iškart.
2. **Tenant izoliacija.** `bob` mato tik savo erdvę. Bandymas atidaryti alice lentą (`/#board=<id>` arba
   API) grąžina 404.
3. **Rolės.** carol (GUEST) gali redaguoti, bet nemato Run ir „Alpha internal“. Alice įjungia
   „Svečiai gali vykdyti kodą“: carol perkrauna puslapį ir gali paleisti kodą. Alice nuima
   „Matoma svečiams“: carol iškart išmetama iš lentos.
4. **Planai.** Python blokas su begaliniu ciklu: bob (FREE) gauna `TIMEOUT` po 5 s, alice (PRO) po 10 s.
   Trys bob blokai vienu metu: trečias gauna „Tavo planas leidžia vykdyti 2 programas vienu metu“.
5. **Registracija.** `/register`: naujas naudotojas gauna savo FREE erdvę su lenta „My first board“.
6. **Svečias.** Alice nukopijuoja kvietimo nuorodą. Kitoje naršyklėje `/join`: vardas ir kodas,
   alice paspaudžia varpelį ir „Priimti“, svečias atsiduria lentoje.

### Stabdymas ir duomenų išvalymas

```bash
docker compose down         # sustabdo; duomenys lieka db-data tome
docker compose down -v      # SUSTABDO IR IŠTRINA duomenų bazę (demo duomenys bus sukurti iš naujo)
```

### Paleidimas iš IDE (kūrimui)

```bash
docker compose up -d db sandbox-image python-sandbox-image
npm --prefix frontend ci && npm --prefix frontend run build    # sugeneruoja static/app.js ir static/auth.js
# aplinkos kintamieji: DATABASE_PASSWORD=<POSTGRES_PASSWORD>, DEMO_PASSWORD_PREFIX=demopass
./mvnw spring-boot:run
```

## Konfigūracija

Visos ribos yra `src/main/resources/application.properties`, slaptažodžiai ir adresai ateina iš aplinkos.

| Kintamasis | Kam |
|---|---|
| `POSTGRES_PASSWORD` (`.env`) | DB slaptažodis (compose perduoda kaip `DATABASE_PASSWORD`) |
| `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` | DB prisijungimas |
| `DEMO_PASSWORD_PREFIX` | demo paskyrų slaptažodžių priešdėlis; nenustačius demo paskyrų nėra |
| `EXECUTION_IMAGE`, `PYTHON_IMAGE` | vykdymo atvaizdai (numatytieji `eclipse-temurin:21-jdk`, `python:3.13-slim`) |

| Nustatymas | Reikšmė |
|---|---|
| `devboard.execution.run-timeout` | 10 s: serverio riba, planas jos neperžengia |
| `devboard.execution.max-concurrent` | 4 programos vienu metu visam serveriui |
| `devboard.plans.free.*` | 5 s, 2 programos vienu metu darbo erdvei |
| `devboard.plans.pro.*` | 10 s, 4 programos vienu metu darbo erdvei |

## Testai

| Komanda | Kas paleidžiama | Prielaidos |
|---|---|---|
| `./mvnw test` | 58 testai: vykdymo sprendimų logika (Java ir Python), rolių lentelė, planų ribos, svečių užklausos, slaptieji kodai; API testai su tikru HTTP serveriu ir H2 DB (prisijungimas, CSRF, REST ir WebSocket izoliacija, rolės, svečiai, registracija, realus laikas, sluoksniai) | tik JDK |
| `./mvnw verify` | papildomai 22 `*IT`: `DockerSandboxIT` (13, tikri Java konteineriai), `PythonSandboxIT` (7, tikri Python konteineriai), `ExecutionApiIT` (API atsako vykdymo metu), `BrowserE2EIT` (Chrome: Run per UI, dvi sesijos) | veikiantis Docker, Chrome, sukurtas klientas |

Be Docker integraciniai testai **nepraeina** (jie nepraleidžiami tyliai).

### Rezultatai

Paleista 2026-12-13, Windows 11, JDK 26.0.1, Docker Desktop (WSL 2):

| Testai | Rezultatas |
|---|---|
| `./mvnw test` | **58/58** |
| `./mvnw verify` (`*IT`) | **22/22**, BUILD SUCCESS, 2:55 min |
| `BrowserE2EIT` | **1/1** |
| `ExecutionApiIT` | **1/1** |
| `DockerSandboxIT` | **13/13** |
| `PythonSandboxIT` | **7/7** |

Visa išvestis ir našumo matavimas (rikiavimas sandbox'e, mediana ir p95): [docs/irodymai/REZULTATAI.md](docs/irodymai/REZULTATAI.md).

Rankiniu būdu patikrinta per `docker compose up --build` (2026-12-13):
- Python blokas sandbox'e: `uid 65534` (nobody), `CapEff`/`CapPrm`/`CapBnd` = 0, `NoNewPrivs: 1`, `setuid(0)` atmestas;
- begalinis ciklas: FREE gauna `TIMEOUT` su „Program exceeded 5 s“, PRO su „Program exceeded 10 s“;
- FREE: 3 vienu metu, trečias gauna HTTP 429; PRO: 5 vienu metu, penktas gauna HTTP 429.

Pastaba: ribos patikrintos Docker Desktop (WSL 2) aplinkoje; kitoje Linux / Docker konfigūracijoje testus
reikėtų paleisti iš naujo.

## Code Execution Engine: saugumo ribos

Kiekvienas Run sukuria atskirą trumpalaikį konteinerį. Bendra logika yra `DockerSandboxExecutor`,
kalbos skirtumai `DockerJavaExecutor` ir `DockerPythonExecutor`:

```
docker run -d --rm --network none --memory 256m --memory-swap 256m --cpus 0.5 --pids-limit 128
  --read-only --tmpfs /work:size=16m,noexec,nosuid,nodev --tmpfs /tmp:size=16m,noexec,nosuid,nodev
  --user 65534:65534 --cap-drop ALL --security-opt no-new-privileges <atvaizdas> sleep 55
docker exec -i <c> sh -c 'cat > /work/Main.java'     # arba /work/main.py; kodas per stdin
docker exec <c> javac ...  |  python3 -I -B -c "ast.parse(...)"   # kompiliavimas / sintaksės patikra, 15 s
docker exec <c> java -Xmx128m ... Main  |  python3 -I -B -u /work/main.py   # vykdymas, plano riba (≤ 10 s)
docker rm -f <c>                                     # visada (finally), nužudo VISUS konteinerio procesus
```

| Sritis | Riba | Būsena viršijus |
|---|---|---|
| Vykdymo laikas | plano riba (FREE 5 s, PRO 10 s), niekada daugiau nei serverio 10 s | `TIMEOUT`, konteineris su visais procesais pašalinamas |
| Kompiliavimas / sintaksės patikra | 15 s | `TIMEOUT` |
| RAM | 256 MiB visam konteineriui, be swap | `MEMORY_LIMIT_EXCEEDED`, jei branduolio cgroup `memory.events` rodo `oom_kill > 0` |
| Kalbos atmintis | Java `-Xmx128m`; Python `MemoryError` | `MEMORY_LIMIT_EXCEEDED` |
| CPU | 0,5 CPU kvota | tik lėtina; ilgas darbas baigiasi `TIMEOUT` |
| Failai | šaknis read-only; rašoma tik `/work` ir `/tmp` (tmpfs po 16 MiB, `noexec`); host katalogai neprijungti | rašymo klaida programoje |
| Tinklas | `--network none` (tik `lo`) | prisijungimas nepavyksta |
| Išvestis | 64 KiB stdout + stderr bendrai | `OUTPUT_LIMIT_EXCEEDED`, konteineris pašalinamas |
| Procesai / gijos | `--pids-limit 128` | nauja gija / procesas nesukuriamas |
| Naudotojas | `nobody` (65534), be capabilities, `no-new-privileges` | — |
| Lygiagretumas | plano riba darbo erdvei ir 4 visam serveriui | HTTP 429 |
| Kodo dydis | ≤ 64 KiB | HTTP 413 |

Kitos būsenos: `SUCCESS`, `COMPILATION_ERROR` (Java `javac` klaida arba Python `SyntaxError`),
`RUNTIME_ERROR` (įskaitant exit 137 be OOM įrodymo), `UNSUPPORTED_LANGUAGE`, `EXECUTION_ERROR`
(Docker nepasiekiamas arba konteinerio nepavyko paleisti; niekada nerodoma kaip sėkmė).

**Pasitikėjimo riba.** Aplikacija valdo Docker per `/var/run/docker.sock`. Ši prieiga prilygsta root
teisėms Docker serveryje, todėl ją turi tik aplikacijos konteineris. Vykdymo konteineriai socket'o,
tinklo, DB ir aplikacijos paslapčių nemato. Docker nėra absoliuti apsauga: branduolio ar runtime spraga
leistų pabėgti iš konteinerio. Stipresnei izoliacijai reikėtų gVisor, Kata ar atskiros VM.

## Darbo erdvės, rolės, planai, svečiai

- **Tenant** yra darbo erdvė (`Workspace`). Kiekviena lentos užklausa ieško lentos per narystę
  (`BoardRepository.findAccessible`), todėl kliento pateiktas `id` teisės nesuteikia. Svetima lenta: 404.
- **Rolės:** OWNER (viskas) ir GUEST (mato ir redaguoja tik svečiams rodomas lentas; kodą vykdo tik jei
  savininkas leidžia). Teisės tikrinamos serveryje (`Workspace.allows`), UI tik paslepia mygtukus.
  Svečias be teisės gauna 403.
- **Per-tenant nustatymai:** planas FREE / PRO, „Svečiai gali vykdyti kodą“, lentos „Matoma svečiams“
  (naujos lentos paslėptos), kvietimo kodas. Plano keitimas yra demo jungiklis, be mokėjimo.
- **Registracija:** `POST /api/register` sukuria naudotoją, jo FREE erdvę (OWNER) ir pirmą lentą.
- **Svečias:** kvietimo kodas → užklausa (DB saugomas tik žetono SHA-256) → savininkas priima arba atmeta →
  svečias gauna sesiją. Užklausa galioja 5 min, laukiančių daugiausia 5. Svečio paskyra ištrinama, kai
  baigiasi jo sesija (`GuestCleanup`).
- **Sesijos** saugomos PostgreSQL (Spring Session JDBC), todėl aplikacija neturi prisijungimo būsenos
  atmintyje: restartas ar antra instancija nieko neatjungia. CSRF (SPA režimas, `X-XSRF-TOKEN`), BCrypt.
- **WebSocket** `/ws/boards/{id}`: prieš prisijungimą tikrinama sesija ir prieiga, tik tas pats origin.
  Kanalas tik serverio pranešimams; kliento žinutė uždaro ryšį (1008). Paslėpus lentą, svečių ryšiai
  uždaromi (4403).
- **Konfliktai:** paskutinis įrašas laimi visam elementui. Paspaustas elementas iškeliamas į viršų visiems
  (sluoksnio numerį skiria serveris).
- **Klaidos:** atmetimų priežastis serveris perduoda (`ApiErrors`), o naršyklė parodo lietuvišką
  paaiškinimą, pvz. „Tavo planas leidžia vykdyti 2 programas vienu metu“.
