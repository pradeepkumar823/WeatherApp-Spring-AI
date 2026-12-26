package com.App.Weather.tools;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Service
public class WeatherTool {

    private static final long CACHE_TTL_NANOS = Duration.ofMinutes(2).toNanos();
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final ParameterizedTypeReference<Map<String, Object>> MAP_RESPONSE_TYPE =
            new ParameterizedTypeReference<>() {};

    private final Logger logger = LoggerFactory.getLogger(getClass());
    private final RestClient restClient;
    private final ConcurrentHashMap<String, CachedWeather> weatherCache = new ConcurrentHashMap<>();

    public WeatherTool(RestClient restClient) {
        this.restClient = restClient;
    }

    @Value("${app.Weather.api-key}")
    private String weatherApiKey;

    @Tool(description = "Get current weather for a city.")
    public String getWeather(
            @ToolParam(description = "City name with country if ambiguous (e.g. 'Delhi, India').") String city) {
        long startNanos = System.nanoTime();
        if (!StringUtils.hasText(city)) {
            return "City name is required.";
        }
        String queryCity = (city.trim().equalsIgnoreCase("Delhi"))
                ? "Delhi, India"
                : city.trim();

        String cacheKey = queryCity.toLowerCase(Locale.ROOT);
        long now = System.nanoTime();
        CachedWeather cached = weatherCache.get(cacheKey);
        if (cached != null && (now - cached.storedAtNanos()) < CACHE_TTL_NANOS) {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
            logger.info("[WeatherTool] city='{}' cache=HIT latency={} ms", queryCity, elapsedMs);
            return cached.summary();
        }

        if (!StringUtils.hasText(weatherApiKey)) {
            return "WeatherAPI is not configured. Set WEATHER_API_KEY.";
        }

        Map<String, Object> response;
        try {
            response = restClient
                    .get()
                    .uri(builder -> builder
                            .path("/current.json")
                            .queryParam("key", weatherApiKey)
                            .queryParam("q", queryCity)
                            .queryParam("aqi", "no")
                            .build())
                    .retrieve()
                    .body(MAP_RESPONSE_TYPE);
        } catch (RestClientResponseException ex) {
            logger.warn("[WeatherTool] city='{}' WeatherAPI returned HTTP {}: {}", queryCity,
                    ex.getStatusCode().value(), ex.getResponseBodyAsString());
            return "WeatherAPI request failed with HTTP " + ex.getStatusCode().value() + ".";
        } catch (RestClientException ex) {
            logger.warn("[WeatherTool] city='{}' WeatherAPI request failed: {}", queryCity, ex.getMessage());
            return "Unable to reach WeatherAPI right now.";
        }

        String summary = formatCompactSummary(response);
        if (response != null) {
            if (weatherCache.size() >= MAX_CACHE_ENTRIES) {
                weatherCache.clear();
            }
            weatherCache.put(cacheKey, new CachedWeather(summary, System.nanoTime()));
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        logger.info("[WeatherTool] city='{}' cache=MISS latency={} ms", queryCity, elapsedMs);
        return summary;
    }

    @SuppressWarnings("unchecked")
    private String formatCompactSummary(Map<String, Object> response) {
        if (response == null) {
            return "No weather data found.";
        }
        Object locObj = response.get("location");
        Object curObj = response.get("current");
        if (!(locObj instanceof Map<?, ?> loc) || !(curObj instanceof Map<?, ?> cur)) {
            return response.toString();
        }

        Object condObj = cur.get("condition");
        String condition = (condObj instanceof Map<?, ?> cond) ? String.valueOf(cond.get("text")) : "";

        return String.format(
                "Location: %s, %s, %s (localtime %s) | Temp: %sC (%sF), feels like %sC | Condition: %s | Wind: %s kph (%s mph) %s | Humidity: %s%% | Visibility: %s km | UV: %s | Precip: %s mm | Updated: %s",
                loc.get("name"), loc.get("region"), loc.get("country"), loc.get("localtime"),
                cur.get("temp_c"), cur.get("temp_f"), cur.get("feelslike_c"),
                condition,
                cur.get("wind_kph"), cur.get("wind_mph"), cur.get("wind_dir"),
                cur.get("humidity"), cur.get("vis_km"), cur.get("uv"),
                cur.get("precip_mm"), cur.get("last_updated"));
    }

    private record CachedWeather(String summary, long storedAtNanos) {
    }
}
