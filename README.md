# Spring AI Weather & Time Assistant

A **Spring Boot 4.2 + Spring AI 2.0.1** application demonstrating **AI tool calling**, **multi-provider LLM switching (Groq & Google Gemini)**, **custom Before/After Spring AI Advisors**, **real-time Server-Sent Events (SSE) token streaming**, **in-memory weather caching**, and **horizontal scaling with Docker Compose & Nginx**.

---

## Features

- **Multi-Provider LLM Routing:** Switch between **Groq** (`openai/gpt-oss-20b`) and **Google Gemini** (`gemini-3.5-flash-lite`) per request using `?provider=groq` or `?provider=gemini` via dedicated `ChatClient` beans in `AiConfig`.
- **Spring AI Tool Calling (`@Tool`):**
  - `WeatherTool.getWeather(city)` fetches live weather from [WeatherAPI](https://www.weatherapi.com/) with a bounded 2-minute in-memory TTL cache, compact response formatting, and disambiguation for `"Delhi"` → `"Delhi, India"`.
  - `SimpleDateTimeTool` provides `getCurrentDateTime()` and `setAlarm(time)` (ISO-8601).
- **Custom Spring AI Advisors (`BaseAdvisor`):**
  - `BeforePromptAdvisor`: Inspects incoming prompts, logs queries once, injects concise system instructions on initial calls, and detects `ToolResponseMessage` on follow-up tool synthesis calls to avoid duplicate logging.
  - `AfterResponseAdvisor`: Measures per-call LLM duration and Time to First Token (TTFT), validates/formats final responses, and logs cancellations and stream errors.
- **Real-Time SSE Streaming (`Flux`):** `GET /chat/stream` streams tokens progressively as `ServerSentEvent<String>` (`data:` chunks, `event: done`, `event: error`) alongside the blocking `GET /chat` endpoint.
- **Horizontal Scaling & Load Balancing:** `docker-compose.yml` runs **3 replicas** of `weather-app` behind an **Nginx** reverse proxy (`nginx.conf`) with Docker DNS round-robin (`127.0.0.11`) and `proxy_buffering off` for real-time SSE.

---

## Architecture & Request Flow

```text
Client (Browser / curl / Postman)
   │
   ▼  HTTP :90 (Docker + Nginx) or :8081 (Local)
[ Nginx Load Balancer ]  (nginx.conf, proxy_buffering off)
   ├──► weather-app-1 :9081
   ├──► weather-app-2 :9081
   └──► weather-app-3 :9081
          │
          ▼
   ChatController (/chat or /chat/stream) ──► ChatService (selects Groq or Gemini)
          │
          ▼
   ToolCallingAdvisor
     ├── BeforePromptAdvisor  (logs query, adds system instructions on Call #1)
     ├── AfterResponseAdvisor (times LLM call, tracks TTFT, validates output)
     └── LLM (Groq / Gemini)
            │  Call #1: requests getWeather("Delhi, India")
            ▼
         WeatherTool (2-min TTL cache ─► miss ─► RestClient HTTP/1.1 ─► WeatherAPI)
            │  Call #2: synthesizes final answer from compact weather summary
            ▼
         Streams tokens via SSE / returns String
```

---

## Project Structure

```text
Weather/
├── .env.example                                   # Safe template for required API keys
├── secrets/                                       # Git-ignored local folder for real credentials
│   └── credentials.env                            # Your local API keys (never committed)
├── Dockerfile                                     # Packages target/Weather-*.jar on Temurin 17 JRE Alpine
├── docker-compose.yml                             # 3 weather-app replicas + Nginx load balancer
├── nginx.conf                                     # Dynamic Docker DNS load balancing + SSE config
├── pom.xml                                        # Spring Boot 4.2.0, Spring AI 2.0.1, Actuator
└── src/
    ├── main/
    │   ├── java/com/App/Weather/
    │   │   ├── WeatherApplication.java            # Application entry point
    │   │   ├── advisor/
    │   │   │   ├── BeforePromptAdvisor.java       # Pre-processes prompts & avoids duplicate logs
    │   │   │   └── AfterResponseAdvisor.java      # Measures TTFT/latency & formats responses
    │   │   ├── config/
    │   │   │   └── AiConfig.java                  # Groq/Gemini ChatClients, reasoningEffort, RestClient
    │   │   ├── controller/
    │   │   │   └── ChatController.java            # /chat, /chat/stream (SSE), and /instance
    │   │   ├── services/
    │   │   │   └── ChatService.java               # Blocking & reactive Flux chat orchestration
    │   │   └── tools/
    │   │       ├── WeatherTool.java               # WeatherAPI @Tool with 2-min TTL cache
    │   │       └── SimpleDateTimeTool.java        # Current date/time & alarm @Tool methods
    │   └── resources/
    │       └── application.properties             # Imports secrets/credentials.env & app settings
    └── test/
        └── java/com/App/Weather/
            └── WeatherApplicationTests.java       # Spring context & WeatherTool integration test
```

---

## Prerequisites

- **Java 17**
- **Maven 3.9+** (or `./mvnw` / `mvnw.cmd`)
- **Docker Desktop** (only if running horizontally scaled replicas with Nginx)
- API keys (free tiers supported):
  - **Groq API Key:** [console.groq.com/keys](https://console.groq.com/keys)
  - **Google AI Studio (Gemini) API Key:** [aistudio.google.com/api-keys](https://aistudio.google.com/api-keys)
  - **WeatherAPI Key:** [weatherapi.com](https://www.weatherapi.com/)

---

## Safe Credentials Setup

API keys are loaded from `secrets/credentials.env` (which is ignored by `.gitignore` and `.dockerignore`).

1. Create the `secrets` folder and copy `.env.example` into `secrets/credentials.env`:
   ```powershell
   New-Item -ItemType Directory -Force -Path secrets
   Copy-Item .env.example secrets/credentials.env
   ```
2. Open `secrets/credentials.env` and set your keys:
   ```env
   GROQ_API_KEY=your_groq_api_key_here
   GEMINI_API_KEY=your_google_ai_studio_api_key_here
   WEATHER_API_KEY=your_weatherapi_key_here
   ```
3. Verify `secrets/credentials.env` is ignored before pushing to GitHub:
   ```powershell
   git status
   ```

---

## How to Run

### Option 1: Run Locally (Port `8081`)
```powershell
mvn spring-boot:run
```
Or run `WeatherApplication.java` directly from your IDE.

### Option 2: Run Horizontally Scaled with Docker + Nginx (Port `90`)
1. Start **Docker Desktop**.
2. Package the Spring Boot JAR and start 3 replicas + Nginx:
   ```powershell
   mvn -DskipTests package
   docker compose up -d --build
   docker compose ps
   ```
3. Stop containers when finished:
   ```powershell
   docker compose down
   ```

---

## API Endpoints & Testing

*(Use port `8081` when running locally, or port `90` when running via Docker + Nginx.)*

| Endpoint | Description |
| :--- | :--- |
| `GET /chat?q=...&provider=groq` | Blocking AI response (`provider`: `groq` or `gemini`, default `groq`) |
| `GET /chat/stream?q=...&provider=gemini` | Real-time SSE token stream (`data:` chunks, `event: done`, `event: error`) |
| `GET /instance` | Returns the container/host instance handling the request |
| `GET /actuator/health` | Health check endpoint (`{"status":"UP"}`) |

### Test Examples (PowerShell / `curl.exe`)

- **Real-time SSE stream (Gemini + WeatherTool):**
  ```powershell
  curl.exe -N "http://localhost:8081/chat/stream?q=What%20is%20the%20weather%20in%20Delhi&provider=gemini"
  ```
- **Real-time SSE stream (Groq + WeatherTool):**
  ```powershell
  curl.exe -N "http://localhost:8081/chat/stream?q=What%20is%20the%20weather%20in%20Delhi&provider=groq"
  ```
- **Blocking chat:**
  ```powershell
  curl.exe -s "http://localhost:8081/chat?q=What%20is%20the%20current%20date%20and%20time&provider=groq"
  ```
- **Verify load balancing across 3 Docker replicas (port `90`):**
  ```powershell
  1..6 | ForEach-Object { (Invoke-WebRequest http://localhost:90/instance -UseBasicParsing).Content }
  ```

### Browser `EventSource` Test
Open DevTools Console on `http://localhost:8081/actuator/health` (or `:90`) and run:
```javascript
const es = new EventSource('/chat/stream?q=What%20is%20the%20weather%20in%20Delhi&provider=gemini');
es.onmessage = (e) => console.log(e.data);
es.addEventListener('done', () => es.close());
es.addEventListener('error', (e) => { console.error(e.data); es.close(); });
```

---

## Key Configuration (`application.properties`)

| Property | Default | Description |
| :--- | :--- | :--- |
| `server.port` | `${PORT:8081}` | App port (`9081` inside Docker) |
| `spring.mvc.async.request-timeout` | `120000` | Async SSE timeout ceiling in ms (120s) |
| `app.ai.temperature` | `${APP_AI_TEMPERATURE:0.3}` | Sampling temperature for Groq & Gemini |
| `app.groq.model` | `${GROQ_MODEL:openai/gpt-oss-20b}` | Groq tool-capable model |
| `app.gemini.model` | `${GEMINI_MODEL:gemini-3.5-flash-lite}` | Gemini tool-capable model |
| `app.gemini.reasoning-effort` | `${GEMINI_REASONING_EFFORT:low}` | Controls Gemini thinking latency |

---

## Running Tests

```powershell
mvn test
```
> **Note:** `WeatherApplicationTests` loads the Spring context using `secrets/credentials.env` and calls the live WeatherAPI endpoint.
