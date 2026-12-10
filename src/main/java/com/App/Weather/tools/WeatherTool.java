package com.App.Weather.tools;

import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.Map;

@Service
public class WeatherTool {

    private final RestClient restClient;

    public WeatherTool(RestClient restClient) {
        this.restClient = restClient;
    }

    @Value("${app.Weather.api-key}")
    private String weatherApiKey;

    @Tool(description = "get weather information of the given city.")
    public String getWeather(@ToolParam(description = "city of which we want to get weather information.") String city) {
        // external api user karni to get weather information

        // RestTemplate, RestClient
        System.out.println("get weather information of given city.");
        var response = restClient
                .get()
                .uri(builder -> builder
                        .path("/current.json")
                        .queryParam("key", weatherApiKey)
                        .queryParam("q", city)
                        .build())
                .retrieve()
                .body(new ParameterizedTypeReference<Map<String, Object>>() {
                });

        return response != null ? response.toString() : "No weather data found.";
    }

}
