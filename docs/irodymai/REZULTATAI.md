# III etapo patikrų rezultatai

Visi skaičiai šiame faile paimti iš tikrų paleidimų 2026-12-13. Žalios išvestys yra šiame aplanke.

**Aplinka:** Windows 11, JDK 26.0.1 (kodas kompiliuojamas `release 21`), Docker Desktop (WSL 2, cgroup v2).
Sandbox atvaizdai: `eclipse-temurin:21-jdk`, `python:3.13-slim`. Kiekvienas sandbox konteineris gauna
**0,5 CPU kvotą** (`--cpus 0.5`), nepriklausomai nuo kompiuterio procesoriaus.

## 1. Testai

| Komanda | Rezultatas | Įrodymas |
|---|---|---|
| `./mvnw test` | 58/58 | [verify-2026-12-13.txt](verify-2026-12-13.txt) |
| `./mvnw verify` (papildomai `*IT`) | 22/22: `DockerSandboxIT` 13, `PythonSandboxIT` 7, `ExecutionApiIT` 1, `BrowserE2EIT` 1 | [verify-2026-12-13.txt](verify-2026-12-13.txt) |

`verify` išvestis įrašyta pilnai, tik viena testo įvesties eilutė (65 537 raidės „x“, kuriomis tikrinama turinio
dydžio riba) sutrumpinta.

Rankiniu būdu per `docker compose up --build` patikrinta: Python bloke `uid 65534`, `CapEff` / `CapPrm` / `CapBnd` = 0,
`NoNewPrivs: 1`, `setuid(0)` atmestas; begalinis ciklas FREE plane baigiasi „Program exceeded 5 s“, PRO plane
„Program exceeded 10 s“; FREE trečias vienalaikis Run ir PRO penktas gauna HTTP 429.

## 2. Našumas: rikiavimas sandbox'e

**Ką matuojame:** kaip greitai naudotojo kodas veikia mūsų sandbox'e su 0,5 CPU riba ir kaip laikas auga didėjant
duomenims. Klasė [SortingMeasurement.java](../../src/test/java/com/example/realtimedevboard/execution/SortingMeasurement.java),
paleidimas: `./mvnw -Dtest=SortingMeasurement test` (reikia Docker; su `test` ir `verify` savaime nepasileidžia).

**Sąlygos:**
- Kalbos: Java ir Python. Algoritmai: insertion sort (O(n²)) ir merge sort (O(n log n)), abu parašyti patiems,
  vienodai abiem kalbomis.
- Dydžiai: 100, 200, 400, 800, 1 600 elementų, reikšmės nuo 1 iki n.
- Duomenys: LCG generatorius `state = (state × 1103515245 + 12345) mod 2³¹` su seed 42, ta pati formulė abiem
  kalbomis. Kad masyvai identiški, įrodo `DATA` eilutės (dydis, suma, pirmas, paskutinis elementas), kurios abiem kalbomis sutapo,
  pvz. `DATA 1600 1254560 28 1259`. Testas nukristų, jei nesutaptų.
- Kiekvienas (kalba, dydis) yra atskiras Run tikrame sandbox'e su produkcijos ribomis, išskyrus vykdymo laiką
  (60 s vietoj 10 s, nes Python insertion sort su 1 600 elementų 60 kartų į 10 s netilptų).
- Programos viduje: 10 apšilimų, tada 50 matavimų. Matuojamas tik rikiavimas (`System.nanoTime()` /
  `time.perf_counter_ns()`); masyvo kopijavimas ir patikra į laiką neįeina. Kiekvieną kartą patikrinama, kad masyvas
  surikiuotas ir abu algoritmai davė tą patį rezultatą.
- Mediana: dviejų vidurinių reikšmių vidurkis. p95: surikiuota reikšmė vietoje ⌈0,95 × 50⌉ = 48.

**Tikslai, nustatyti prieš matuojant:**
1. Merge sort su 1 600 elementų: p95 ≤ 50 ms abiem kalbomis.
2. Insertion sort: padvigubinus n, mediana išauga 3–5 kartus (O(n²) teoriškai duoda 4).

### Rezultatai (ms)

| Kalba | Algoritmas | n | Mediana | p95 | Augimas (mediana / ankstesnio dydžio mediana) | Viso Run, ms |
|---|---|---:|---:|---:|---:|---:|
| Java | insertion | 100 | 0,002 | 0,045 | | 4 731 |
| Java | insertion | 200 | 0,018 | 0,023 | 9,98 | 4 616 |
| Java | insertion | 400 | 0,021 | 0,060 | 1,16 | 5 222 |
| Java | insertion | 800 | 0,082 | 0,257 | 3,90 | 5 239 |
| Java | insertion | 1 600 | 0,630 | 1,287 | 7,68 | 4 377 |
| Java | merge | 100 | 0,002 | 0,002 | | 4 731 |
| Java | merge | 200 | 0,009 | 0,022 | 5,61 | 4 616 |
| Java | merge | 400 | 0,011 | 0,030 | 1,20 | 5 222 |
| Java | merge | 800 | 0,032 | 0,117 | 2,87 | 5 239 |
| Java | merge | 1 600 | 0,135 | **0,291** | 4,25 | 4 377 |
| Python | insertion | 100 | 0,083 | 0,248 | | 1 329 |
| Python | insertion | 200 | 0,324 | 0,804 | 3,91 | 1 212 |
| Python | insertion | 400 | 1,553 | 4,519 | 4,80 | 1 388 |
| Python | insertion | 800 | 8,135 | 67,498 | 5,24 | 2 459 |
| Python | insertion | 1 600 | 89,254 | 168,177 | 10,97 | 7 549 |
| Python | merge | 100 | 0,052 | 0,137 | | 1 329 |
| Python | merge | 200 | 0,113 | 0,246 | 2,15 | 1 212 |
| Python | merge | 400 | 0,302 | 0,870 | 2,68 | 1 388 |
| Python | merge | 800 | 0,710 | 2,699 | 2,35 | 2 459 |
| Python | merge | 1 600 | 1,679 | **6,848** | 2,37 | 7 549 |

Visi 1 000 matavimų: [sorting.csv](sorting.csv). Santrauka: [sorting-summary.csv](sorting-summary.csv).
„Viso Run“ yra viso paleidimo trukmė (konteineris, kompiliavimas, 60 kartojimų abiem algoritmais, išvalymas), todėl ji
vienoda abiem algoritmams.

### Išvados

1. **1 tikslas pasiektas.** Merge sort su 1 600 elementų p95: Java 0,291 ms, Python 6,848 ms (riba 50 ms).
2. **2 tikslas pasiektas iš dalies.**
   - Python insertion sort nuo 100 iki 800 auga 3,91, 4,80 ir 5,24 karto: tai atitinka O(n²).
   - Python 800 → 1 600 augimas 10,97, nes įsijungia **0,5 CPU kvota**. Docker kas 100 ms leidžia konteineriui
     dirbti 50 ms. Su 800 elementų 40 matavimų iš 50 truko ~8 ms, o 10 matavimų ~60 ms: tai tas pats darbas plius iki
     50 ms laukimo, kol kvota atsinaujins (todėl p95 67 ms, nors mediana 8 ms). Su 1 600 elementų vienas rikiavimas
     trunka ilgiau nei kvota, todėl beveik kiekvienas matavimas laukia ir mediana išauga ~2 kartus daugiau, nei lemtų
     algoritmas (4 × ~2,2 ≈ 11). Tai įrodo, kad CPU riba sandbox'e tikrai veikia.
   - Java insertion sort augimas nepastovus (9,98; 1,16; 3,90; 7,68). Laikai yra mikrosekundžių eilės, o kiekvienas
     dydis paleidžiamas naujoje JVM, todėl rezultatą lemia JIT kompiliatoriaus įsijungimo momentas, ne algoritmas.
     10 apšilimų tokiems mažiems darbams per mažai. Patikimesniam Java augimo matavimui reikėtų didesnių masyvų arba
     daugiau apšilimų.
3. **Pačius rikiavimus Java atlieka ~12–140 kartų greičiau nei Python** (merge sort 1 600: 12 kartų, insertion sort 1 600: 140 kartų), bet visas Java Run trunka ~4,4–5,2 s, o Python
   Run ~1,2–1,4 s (kai darbas mažas). Skirtumą lemia ne kodas, o `javac` ir JVM paleidimas su 0,5 CPU. Mažoms
   programoms naudotojas Python rezultatą gauna greičiau.

**Apribojimai:** vienas paleidimas viename kompiuteryje; kito kompiuterio skaičiai skirsis, bet 0,5 CPU kvota
sandbox'e ta pati. Matuojamas naudotojo kodo greitis sandbox'e, ne API apkrova su daug naudotojų (tokio
matavimo nėra).
