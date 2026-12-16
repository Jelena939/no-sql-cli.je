# Lokal CLI för stadstexter, MongoDB, Ollama och Redis

Java 27 + Maven-projekt för gruppuppgiften. Dokument/chunks/vektorer sparas i MongoDB. Redis används endast för resultatcache, frågevektorer, räknare och historik.

## Första start

1. Öppna den här mappen i IntelliJ IDEA som ett Maven-projekt.
2. Kopiera `.env.example` till `.env`. Mallen använder värdena från den lokala Docker-kopplingen (MongoDB 27018 och Redis 6380); ändra dem om din portmappning skiljer sig.
3. Kontrollera att MongoDB Atlas Local, Redis och Ollama körs och att `bge-m3` finns i Ollama (`ollama list`).
4. Kör `se.studentprojekt.cli.Main` i IntelliJ, eller från terminal med Maven:

```powershell
mvn compile exec:java -Dexec.args="help"
```

## CLI-kommandon

Starta `Main` utan Program arguments för att få den interaktiva prompten `city_search>`. Skriv `help` för listan och `exit` för att avsluta. Du kan också köra ett kommando i taget via Program arguments.

```text
check                        Kontrollera anslutning till MongoDB, Redis och Ollama
import <fil-eller-katalog>   Importera .txt/.md, beräkna SHA-256, chunkar och embeddings
search <fråga>               Fulltextsökning
vsearch <fråga>              Semantisk sökning med bge-m3
hsearch <fråga>              Hybrid: kombinerar text- och vektorrankning
history                      Visa de senaste 20 frågorna
stats                        Visa körningsräknare från Redis
help                         Visa hjälp
```

Fullständiga exempel:

```powershell
mvn compile exec:java "-Dexec.args=import data"
mvn compile exec:java "-Dexec.args=vsearch \"vilka städer har en stor hamn?\""
```

## Chunkning

Målet är 400 uppskattade modelltoken med 50 token överlapp. Algoritmen räknar ord och skiljetecken som ungefärliga token och packar hela meningar tills målgränsen nås; den försöker återanvända hela meningar som överlapp. En enskild extremt lång mening delas vid ordgräns. Tokeniseringen är en transparent approximation, eftersom Ollamas embeddings-endpoint inte ger tokenantal per textstycke. Värden går att ändra i `.env`.

Motiveringen för startvärdet: 400 token ger tillräckligt lokalt sammanhang för stadstexter utan att varje chunk blir ett helt dokument. 50 token överlapp (12,5 %) bevarar viss kontext vid chunkgränser. Jämför gärna med testmaterialet och redovisa valet vid demon.

## Automatisk indexering

Vid uppstart/import försöker programmet skapa MongoDB Vector Search-indexet om det saknas. Det kräver en Atlas Local-container med Vector Search-stöd (MongoDB 7.0.5+). Indexbyggnad kan ta en stund. Om din container saknar sökindex-API:t visas ett tydligt fel i CLI.

## Git och hemligheter

`.env` ligger i `.gitignore`; dela aldrig den filen via Git. Lägg bara exempelvärden i `.env.example`. För grupparbete: skapa en branch per ändring och gör små pull requests till `main`.

## Testmaterial

`data/` innehåller korta svenska exempeltexter om Stockholm, Göteborg och Visby. De duger för en första import och för att prova exakta och semantiska frågor. Gruppen kan lägga till egna `.txt`/`.md`-filer där.
