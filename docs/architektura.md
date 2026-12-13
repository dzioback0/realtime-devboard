# Realtime DevBoard: architektūros dokumentas

Kursinio darbo III dalis.

Projektavimo dokumentas (I dalis, papildytas II etape): [projektavimo-dokumentas.md](projektavimo-dokumentas.md).
Paleidimas, demo paskyros ir testų rezultatai: [README.md](../README.md).

## 1. Sistema trumpai

Realtime DevBoard yra realiojo laiko bendradarbiavimo lenta programuotojams. Lentoje kuriami tekstai, figūros,
rodyklės ir Java bei Python kodo blokai. Paspaudus Run, kodas vykdomas atskirame, apribotame Docker
konteineryje, o rezultatas parodomas bloko Execution Console visiems tos lentos žiūrovams.

Sistema veikia kaip SaaS: kiekvienas naudotojas turi darbo erdvę (tenant). Erdvės planas (FREE / PRO)
lemia vykdymo ribas, o kiti žmonės prisijungia kaip svečiai su kvietimo kodu ir savininko leidimu.

**Pagrindinis modulis:** `Code Execution Engine` (paketas `execution`), saugus naudotojo kodo vykdymas.

## 2. Architektūros apžvalga

### 2.1 Vykdymo aplinka (konteineriai)

```mermaid
flowchart TB
    B["Naršyklė<br/>TypeScript klientas (be framework)"]
    subgraph APP["app konteineris: Spring Boot 4.1, Java 21"]
        REST["BoardController<br/>REST: visi pakeitimai, Run"]
        EX["ExecutionService<br/>CodeExecutor"]
        WS["BoardSocketHandler<br/>WebSocket: tik serveris → klientas"]
    end
    DB[("db: PostgreSQL 17<br/>duomenys ir HTTP sesijos")]
    D["Docker serveris"]
    SB["sandbox konteineris, naujas kiekvienam Run<br/>eclipse-temurin:21-jdk arba python:3.13-slim<br/>be tinklo, read-only, nobody, be capabilities"]
    B -->|"REST / JSON"| REST
    REST --> EX
    REST --> WS
    WS -->|"WebSocket pranešimai"| B
    REST -->|JDBC| DB
    EX -->|"docker CLI per /var/run/docker.sock"| D
    D -->|"docker run / exec / rm -f"| SB
```

Viską paleidžia `docker compose up --build`. Konfigūracija ateina iš aplinkos kintamųjų (`.env`),
slaptažodžiai į repozitoriją nepatenka.

### 2.2 Paketai

| Paketas | Atsakomybė | Pagrindinės klasės |
|---|---|---|
| `execution` | Pagrindinis modulis: kalbos parinkimas, ribos, vykdymas Docker konteineryje | `ExecutionService`, `CodeExecutor`, `DockerSandboxExecutor`, `DockerJavaExecutor`, `DockerPythonExecutor`, `ExecutionResult`, `ExecutionStatus`, `TenantQuota` |
| `board` | Lentos ir elementai (REST), realaus laiko pranešimai (WebSocket) | `BoardController`, `BoardSocketHandler`, `Board`, `BoardElement`, `BoardRepository` |
| `workspace` | Tenant'ai, naudotojai, rolės, planai, registracija, svečiai, saugumas | `Workspace`, `Membership`, `WorkspaceRole`, `Permission`, `Plan`, `SecurityConfig`, `RegistrationController`, `JoinRequestController`, `GuestCleanup` |
| šaknis | Bendri dalykai | `ApiErrors` (klaidų atsakymai), `HealthController` |

Priklausomybių kryptis: `board` naudoja `workspace` (teisėms) ir `execution` (Run). `execution` nieko nežino
apie lentas ar naudotojus: gauna tik kalbą, kodą ir `TenantQuota` (tenant id, laiko ir lygiagretumo ribos).
Dėl to pagrindinį modulį galima testuoti atskirai.

## 3. Duomenų modelis

```mermaid
erDiagram
    AppUser ||--o{ Membership : "turi"
    Workspace ||--o{ Membership : "turi"
    Workspace ||--o{ Board : "turi"
    Board ||--o{ BoardElement : "turi"
    Workspace ||--o{ JoinRequest : "gauna"
    AppUser |o--o{ JoinRequest : "svečio paskyra"
    AppUser {
        Long id PK
        string username UK
        string passwordHash "BCrypt"
    }
    Workspace {
        Long id PK
        string name
        string plan "FREE / PRO"
        string inviteCode UK
        boolean guestsMayRun
    }
    Membership {
        Long id PK
        Long workspace_id FK
        Long user_id FK
        string role "OWNER / GUEST"
    }
    Board {
        Long id PK
        Long workspace_id FK
        string name
        boolean guestVisible
    }
    BoardElement {
        Long id PK
        Long board_id FK
        string type "TEXT / SHAPE / CODE / ARROW"
        int x
        int y
        int width
        int height
        int z "sluoksnis"
        string content
        string language "JAVA / PYTHON"
        string runStatus "paskutinis rezultatas"
    }
    JoinRequest {
        Long id PK
        Long workspace_id FK
        string guestName
        string tokenHash "SHA-256"
        string status
        Instant createdAt
        Long guest_id FK
    }
```

- `Membership` sieja naudotoją su darbo erdve ir turi rolę (`OWNER` arba `GUEST`). Pora (workspace, user) unikali.
- `BoardElement.type`: `TEXT`, `SHAPE`, `CODE`, `ARROW`. Kodo blokas turi `language` (`JAVA` / `PYTHON`).
  Paskutinis vykdymo rezultatas saugomas tame pačiame elemente, todėl naujai prisijungęs žiūrovas jį mato.
- `JoinRequest` saugo tik svečio žetono SHA-256 maišą, ne patį žetoną.
- HTTP sesijos saugomos PostgreSQL lentelėje `SPRING_SESSION` (Spring Session JDBC).

## 4. Pagrindinis modulis: Code Execution Engine

### 4.1 Run kelias

```mermaid
sequenceDiagram
    actor U as Naudotojas
    participant C as BoardController
    participant S as ExecutionService
    participant E as DockerSandboxExecutor
    participant D as Docker
    participant W as BoardSocketHandler
    U->>C: POST /api/boards/{boardId}/elements/{elementId}/run
    C->>C: findAccessible ir teisė RUN (kitaip 404 / 403)
    C->>S: execute(kalba, kodas, TenantQuota)
    S->>S: Language.parse → CodeExecutor (nėra → UNSUPPORTED_LANGUAGE)
    S->>S: tuščias kodas → 400, daugiau nei 64 KiB → 413
    S->>S: darbo erdvės ir serverio semaforai (pilni → 429)
    S->>E: execute(kodas, min(plano riba, 10 s))
    E->>D: docker run -d su ribomis, sleep 55
    E->>D: docker exec: kodas per stdin į /work
    E->>D: docker exec: kompiliavimas arba sintaksės patikra (15 s)
    E->>D: docker exec: vykdymas (plano laikas)
    E->>D: docker rm -f (visada, finally)
    E-->>S: ExecutionResult (būsena, stdout, stderr)
    S-->>C: ExecutionResult
    C->>C: elementas nuskaitomas iš naujo, recordRun(rezultatas), save
    C->>W: publish(boardId, upsert)
    W-->>U: rezultatas visiems lentos žiūrovams
    C-->>U: HTTP atsakymas
```

### 4.2 Projektavimo šablonai

- **Strategy:** `CodeExecutor` interfeisas su `language()` ir `execute(...)`. `ExecutionService` gauna visus
  `CodeExecutor` Spring bean'us ir laiko juos `Map<Language, CodeExecutor>`. Nauja kalba yra nauja klasė su
  `@Component` ir viena `Language` reikšmė, o `ExecutionService` keisti nereikia (Open/Closed principas).
- **Template method:** `DockerSandboxExecutor` (abstrakti klasė) turi bendrą algoritmą: konteinerio paleidimą,
  ribas, laikų kontrolę, išvesties ribą, OOM nustatymą ir valymą. Poklasiai užpildo tik kalbos skirtumus:
  atvaizdą, failo vardą, kompiliavimo ir vykdymo komandas, kompiliavimo klaidos ir atminties klaidos atpažinimą.

| Žingsnis | `DockerJavaExecutor` | `DockerPythonExecutor` |
|---|---|---|
| Atvaizdas | `eclipse-temurin:21-jdk` | `python:3.13-slim` |
| Failas | `/work/Main.java` | `/work/main.py` |
| Kompiliavimas | `javac` | `python3 -I -B -c "ast.parse(...)"` (tik sintaksės patikra) |
| Vykdymas | `java -Xmx128m ... Main` | `python3 -I -B -u /work/main.py` |
| Atminties klaida | neperimtas `OutOfMemoryError` | `MemoryError` |

### 4.3 Rezultato būsenos

`SUCCESS`, `COMPILATION_ERROR`, `RUNTIME_ERROR`, `TIMEOUT`, `MEMORY_LIMIT_EXCEEDED`, `OUTPUT_LIMIT_EXCEEDED`,
`UNSUPPORTED_LANGUAGE`, `EXECUTION_ERROR`. Taisyklės:
- `MEMORY_LIMIT_EXCEEDED` tik su įrodymu: cgroup `memory.events` rodo `oom_kill > 0` arba kalbos atminties klaida.
  Vien exit kodas 137 yra `RUNTIME_ERROR`, nes tai gali būti bet koks SIGKILL.
- Docker klaida yra `EXECUTION_ERROR` ir niekada nerodoma kaip sėkmė.

## 5. Projektavimo sprendimai: kodėl taip, o ne kitaip

| Sprendimas | Alternatyvos | Kodėl pasirinkta |
|---|---|---|
| Kiekvienam Run naujas Docker konteineris | Vykdyti aplikacijos JVM; vienas ilgai gyvenantis sandbox | Naudotojo kodas atskirtas nuo aplikacijos; po kiekvieno Run neišlieka jokia būsena; `docker rm -f` nužudo visus procesus |
| Konteinerio PID 1 yra `sleep`, komandos per `docker exec` | `docker run` su programa kaip PID 1 | Atskiros kompiliavimo ir vykdymo ribos viename konteineryje; `sleep` su `--rm` yra atsarginis valymas, jei aplikacija nulūžtų |
| Docker valdomas per CLI (`ProcessBuilder`) | docker-java biblioteka | Mažiau priklausomybių, komandas galima parodyti README ir patikrinti rankomis |
| WebSocket tik serverio pranešimams, pakeitimai per REST | STOMP / SockJS; pakeitimai per WS | Visa autorizacija ir validacija vienoje vietoje (REST); WS kliento žinutė uždaro ryšį (1008) |
| Sinchronizuojami elementai, paskutinis įrašas laimi | CRDT / OT simbolių lygiu | I dalyje nustatyta apimtis; lentos elementams užtenka, daug paprasčiau |
| Sluoksnio numerį (`z`) skiria serveris | Klientas skaičiuoja `z` | Visi mato tą pačią tvarką; klientas negali pasirinkti savavališko numerio |
| Sesijos PostgreSQL (Spring Session JDBC) | Sesijos aplikacijos atmintyje; JWT | API neturi būsenos atmintyje: restartas ar antra instancija neatjungia naudotojų; sesiją galima atšaukti (JWT to neleidžia) |
| Dvi rolės: OWNER ir GUEST | OWNER / MEMBER / GUEST | MEMBER beveik nesiskyrė nuo OWNER; mažiau rolių, mažiau painiavos ir testų (pakeista 2026-12-13) |
| Teisės per `Workspace.allows(role, permission)` serveryje | Tikrinti tik UI | UI tik paslepia mygtukus; tikra apsauga serveryje. Ne narys gauna 404 (nesužino, kad lenta yra), narys be teisės gauna 403 |
| Planų ribos: atskiras semaforas darbo erdvei ir bendras serveriui | Tik bendra riba | Viena darbo erdvė negali užimti viso serverio; plano laikas niekada neviršija serverio ribos |
| Svečio žetonas saugomas kaip SHA-256 | Saugoti žetoną atvirai | Nutekėjus DB, žetonais pasinaudoti negalima |
| TypeScript be framework'o, kompiliuoja `tsc` | React / Vite | Mažai priklausomybių; prototipui užtenka; tekstas įterpiamas per `textContent` (XSS) |
| API testai su H2, izoliacija su tikru Docker | Testcontainers PostgreSQL; mock'ai izoliacijai | API testai veikia be Docker; mock neįrodo resursų ribų, todėl ribos tikrinamos tikrais konteineriais |
| Schema per `ddl-auto=update` ir `SchemaUpgrade` | Flyway migracijos | Greičiau prototipui; augant projektui reikėtų Flyway |

## 6. SaaS principai

| Principas | Kaip įgyvendinta | Įrodymas |
|---|---|---|
| Duomenų izoliacija | Kiekviena lenta ieškoma per narystę (`BoardRepository.findAccessible`); svetima lenta grąžina 404; WS handshake tikrina prieigą | `BoardApiTest` (REST ir WS izoliacija) |
| Per-tenant konfigūracija | Planas FREE / PRO, „Svečiai gali vykdyti kodą“, lentos „Matoma svečiams“, kvietimo kodas | `BoardApiTest`, `ExecutionServiceTest` (plano laikas) |
| Rolės | OWNER ir GUEST, teisės `VIEW`, `EDIT`, `RUN`, `MANAGE_BOARDS`, `MANAGE_WORKSPACE` | `WorkspaceRoleTest` (10), `BoardApiTest` |
| Tenant'o sukūrimas | Registracija sukuria naudotoją, jo FREE erdvę ir pirmą lentą | `RegistrationApiTest` |
| Stateless API | Sesijos DB, ne atmintyje | Spring Session JDBC konfigūracija |
| Konteineriai | app, db, abu sandbox atvaizdai Compose faile | `compose.yaml` |
| Konfigūracija per aplinką | `DATABASE_*`, `POSTGRES_PASSWORD`, `DEMO_PASSWORD_PREFIX`, `EXECUTION_IMAGE`, `PYTHON_IMAGE` | `application.properties`, `.env.example` |
| Paleidimas viena komanda | `docker compose up --build` | README |

## 7. Kokybės atributai

### 7.1 Saugumas: nepatikimo kodo vykdymas (pasirinktas I dalyje)

**Scenarijus:** naudotojas paleidžia kodą, kuris bando sunaudoti resursus arba pasiekti sistemą.
**Sėkmės kriterijus:** vykdymas nutraukiamas su aiškia būsena, o pagrindinė sistema lieka veikianti.

| Grėsmė | Taktika | Įrodymas |
|---|---|---|
| Begalinis ciklas | Laiko riba (plano 5 / 10 s), `docker rm -f` | `DockerSandboxIT`, `PythonSandboxIT`; rankiniu būdu FREE „exceeded 5 s“, PRO „exceeded 10 s“ |
| Atminties perpildymas | 256 MiB be swap, Java `-Xmx128m` | `DockerSandboxIT` (heap ir kernel OOM) |
| CPU užėmimas | `--cpus 0.5` | `DockerSandboxIT` (`cpu.max`, CPU / sieninis laikas) |
| Fork bomb / gijos | `--pids-limit 128` | `DockerSandboxIT` |
| Tinklas | `--network none` | Abu `*SandboxIT` (Python: tik `lo` sąsaja) |
| Failų sistema | read-only šaknis, tmpfs `/work` ir `/tmp` su `noexec`, host katalogai neprijungti | Abu `*SandboxIT` |
| Teisių didinimas | `--user 65534`, `--cap-drop ALL`, `no-new-privileges` | Rankiniu būdu: uid 65534, Cap* = 0, `setuid(0)` atmestas |
| Neribota išvestis | 64 KiB riba | `OUTPUT_LIMIT_EXCEEDED` testai |
| Serverio perkrova | Semaforai (planas ir serveris 4), kodas ≤ 64 KiB | `ExecutionServiceTest`; rankiniu būdu HTTP 429 |
| Sistema lieka veikianti | Vykdymas atskirame procese | `ExecutionApiIT`: API atsako vykdymo metu |

**Kaina:** konteinerio paleidimas ir kompiliavimas su 0,5 CPU užtrunka kelias sekundes. Aplikacija turi
Docker socket'ą, o tai prilygsta root teisėms Docker serveryje; tai pasitikėjimo riba. Docker nėra absoliuti
apsauga nuo branduolio spragų; stipresnei izoliacijai reikėtų gVisor, Kata ar atskiros VM.

### 7.2 Duomenų izoliacija tarp darbo erdvių (pridėta II–III etape)

**Scenarijus:** `bob` bando skaityti, keisti ar vykdyti `alice` darbo erdvės lentą per REST arba WebSocket;
svečias bando atidaryti jam paslėptą lentą.
**Sėkmės kriterijus:** jokių svetimų duomenų; ne narys gauna 404, WebSocket ryšys atmetamas arba uždaromas.

**Taktikos:** visos užklausos per `findAccessible`; teisės serveryje; paslėpus lentą, svečių WS ryšiai
uždaromi po transakcijos (kodas 4403); CSRF apsauga; BCrypt slaptažodžiai.
**Įrodymas:** `BoardApiTest` (14), `JoinRequestApiTest` (3), `WorkspaceRoleTest` (10).

### 7.3 Testų rezultatai

`./mvnw test` 58/58; `./mvnw verify` papildomai 22/22 (`DockerSandboxIT` 13, `PythonSandboxIT` 7,
`ExecutionApiIT` 1, `BrowserE2EIT` 1). Windows 11, JDK 26.0.1, Docker Desktop (WSL 2).
Žalios išvestys: [irodymai/REZULTATAI.md](irodymai/REZULTATAI.md).

### 7.4 Našumas: naudotojo kodas sandbox'e

`SortingMeasurement`: insertion sort ir merge sort Java ir Python kalbomis, 100–1 600 elementų, seed 42,
10 apšilimų + 50 matavimų kiekvienam atvejui, tikrame sandbox'e su 0,5 CPU. Tikslai nustatyti prieš matuojant.

| Tikslas | Rezultatas |
|---|---|
| Merge sort, 1 600 elementų, p95 ≤ 50 ms | Pasiektas: Java 0,291 ms, Python 6,848 ms |
| Insertion sort: padvigubinus n, laikas ×3–5 (O(n²)) | Iš dalies: Python 100→800 ×3,9 / ×4,8 / ×5,2; 800→1 600 ×11, nes rikiavimas viršija 0,5 CPU kvotos langą (50 ms per 100 ms); Java laikai mikrosekundžių eilės ir priklauso nuo JIT |

Papildoma išvada: visas Java Run trunka ~4,4–5,2 s, Python ~1,2–1,4 s, nors pats Java kodas greitesnis:
laiką lemia `javac` ir JVM paleidimas su 0,5 CPU. Lentelė ir paaiškinimai: [irodymai/REZULTATAI.md](irodymai/REZULTATAI.md).

## 8. Kas pasikeitė nuo I etapo ir kodėl

| I etape planuota | Dabar | Kodėl |
|---|---|---|
| Tik Java | Java ir Python | Strategy struktūra leido pridėti kalbą viena klase; parodo, kad modulis plečiamas |
| `CodeExecutor` → „Isolated Runtime“ (neapibrėžta) | Atskiras Docker konteineris kiekvienam Run su konkrečiomis ribomis | Docker numatytas I dalyje; konteineris leidžia patikrinti ribas tikrais testais |
| II etape `CodeExecutor` interfeisas nekurtas (buvo tik Java) | `CodeExecutor` + abstraktus `DockerSandboxExecutor` | Atsiradus antrai kalbai, bendra logika iškelta į vieną klasę, kad nesidubliuotų |
| 4 būsenos (`SUCCESS`, `TIMEOUT`, `COMPILATION_ERROR`, `UNSUPPORTED_LANGUAGE`) | 8 būsenos | Testuojant atsirado atvejų, kurių negalima rodyti kaip `RUNTIME_ERROR` (atmintis, išvestis, Docker klaida) |
| Vienas 7 s limitas | Plano riba (FREE 5 s, PRO 10 s), serverio riba 10 s | SaaS reikalavimas: per-tenant konfigūracija; planas negali viršyti serverio ribos |
| „Collaboration Service“ | `BoardController` (REST) + `BoardSocketHandler` (WS tik skaitymui) | Autorizacija vienoje vietoje; mažiau WS žinučių tikrinti |
| Multitenancy neaprašytas | Darbo erdvės, narystės, rolės, planai, registracija, svečiai | 2–3 etapų SaaS reikalavimai |
| II etape trys rolės (OWNER / MEMBER / GUEST) | Dvi rolės | MEMBER beveik nesiskyrė nuo OWNER, painiojo |
| II etape viešos registracijos nebuvo | `POST /api/register` sukuria naudotoją ir jo erdvę | Kiekvienas naujas naudotojas yra naujas tenant'as (SaaS) |
| Sesijos (I dalyje „API neturėtų priklausyti nuo serverio sesijos“) | Sesijos PostgreSQL | Taip API tampa stateless, bet prisijungimas lieka paprastas (formos + cookie) |
| Sintaksės paryškinimas planuotas, II etape nepadarytas | Padarytas (Java ir Python), tekstas per `textContent` | Įgyvendinta III etape |
| Kokybės atributas: saugumas | Saugumas + duomenų izoliacija tarp darbo erdvių | Multitenancy reikalauja įrodyti, kad tenant'ai nemato vieni kitų |
| Sąsaja angliška | Prisijungimo, registracijos ir svečio puslapiai bei klaidos lietuviškai | Aiškūs pranešimai naudotojui (`ApiErrors` + `humanError`) |

Nepasikeitė: pagrindinio modulio atsakomybė, Java + Spring Boot, PostgreSQL, Docker / Compose, TypeScript
klientas, elementų (ne simbolių) sinchronizavimas, AI nėra sistemos funkcionalumo dalis.

## 9. AI panaudojimas

### 9.1 Kokios priemonės ir kam

| Etapas | Priemonė | Kam panaudota |
|---|---|---|
| I (2026-10) | ChatGPT | Idėjų ir realizavimo variantų aptarimas; sistemos idėją, funkcijas ir ribas pasirinkau pats |
| II (2026-11-15) | Claude Code | Prototipo kodas, testai ir projektavimo dokumento atnaujinimas pagal mano užduoties aprašą (išsami lentelė: [projektavimo-dokumentas.md](projektavimo-dokumentas.md), „AI refleksija“) |
| III (2026-12-11–13) | Claude | Didžioji dalis III etapo kodo (registracija, rolės, planai, svečiai, Python, sintaksės spalvos, sluoksniai), testai, README, šis dokumentas, matavimo klasė, komentarų vertimas |
| III | Figma Make | Prisijungimo, registracijos ir svečio puslapių dizainas; perkeltas į paprastą CSS (`auth.css`) |

**Atvirai:** I etape planavau AI naudoti kodo paaiškinimui, klaidų analizei ir idėjoms. Realiai didžiąją dalį
kodo II ir III etape parašė AI. Mano darbas buvo spręsti, ką ir kaip daryti, tikrinti rezultatą rankomis,
reikalauti testų, kurie tikrai ką nors tikrina, ir taisyti tai, kas neatitiko mano sumanymo. AI nėra sistemos
funkcionalumo dalis: vykdymo, teisių ir planų taisyklės yra paprastas Java kodas.

### 9.2 Mano sprendimai ir pataisymai (III etapas)

| Kas | Ką pasiūlė AI arba kaip buvo | Ką nusprendžiau aš                                                                                                                                                |
|---|---|-------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| Rolės | Trys rolės: OWNER, MEMBER, GUEST | MEMBER pašalinau: jis beveik nesiskyrė nuo OWNER ir tik painiojo                                                                                                  |
| Demo duomenys | „Team Alpha / Team Beta“, slaptažodžiai `change-me-demo` | Erdvės pavadintos kaip po registracijos (`alice workspace`), slaptažodžiai `demopass` + vardas                                                                    |
| Svečių teisės | Svečias mato visas erdvės lentas | Naujos lentos paslėptos nuo svečių; savininkas jungikliais valdo „Matoma svečiams“ ir „Svečiai gali vykdyti kodą“                                                 |
| Sluoksniai | Paspaustas elementas likdavo po kitais elementais | Paspaustas elementas iškeliamas į viršų visiems, ne tik man                                                                                                       |
| Planų ribos | Serverio riba 7 s / 2 programos, mažesnė už PRO planą | Pakėliau ribas `application.properties`: serveris 10 s / 4, FREE 5 s / 2, PRO 10 s / 4                                                                            |
| Klaidų pranešimai | Prie mygtukų rodytas neaiškus JSON, prisijungimo formoje naršyklės angliškas burbulas | Visi puslapiai ir klaidos lietuviškai, klaida po lauku, aiški žmogui                                                                                              |
| Slaptažodžio akis | Rodoma tik rašant pirmą kartą | Visada matoma                                                                                                                                                     |
| Testai | Dalis testų galėjo praeiti ir neįrodydami ribos | Patikrinau, ar testai tikrai ką nors tikrina; sustiprinti tinklo, failų ir laiko testai su kontroliniais patikrinimais                                            |
| Našumo matavimas | AI siūlė matuoti viso Run laiką su Hello programa | Pasirinkau rikiavimą su dvigubėjančiais dydžiais (100–1 600) ir fiksuotu seed; AI pasiūlymus matuoti tik rikiavimą ir naudoti vienodą LCG abiem kalbomis priėmiau |
| Diagramos | ASCII schemos | Mermaid diagramos                                                                                                                                                 |

### 9.3 Kaip tikrinau

- **Automatiniai testai:** `./mvnw verify` 80/80 (58 + 22), iš jų 20 izoliacijos testų su tikrais Docker konteineriais.
- **Rankiniai bandymai** sistemoje per `docker compose up --build`: sandbox naudotojas `uid 65534`, visos capabilities 0,
  `setuid(0)` atmestas; begalinis ciklas sustoja po 5 s (FREE) ir 10 s (PRO); per daug vienu metu paleistų programų gauna 429.
  Taip radau ir neaiškius klaidų pranešimus bei neišverstus puslapius.
- **Dokumentų faktų patikra:** paprašiau patikrinti kiekvieną README teiginį su kodu. Rasta ir pašalinta AI įrašyti
  laikai („~6,0 s“, „~10,9 s“), kurių niekas nebuvo išmatavęs; rezultatų lentelėje paliekami tik tikri paleidimai.
- **Klaidos, kurias rado testai ar bandymai:** E2E testas parodė, kad senas WebSocket „aidas“ perrašo dar neišsaugotą
  tekstą; pataisyta. Svečio WebSocket ryšys po lentos paslėpimo neužsidarydavo; pataisyta tikrinant prieigą po transakcijos.
