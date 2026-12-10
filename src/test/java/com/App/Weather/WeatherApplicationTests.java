package com.App.Weather;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import com.App.Weather.tools.WeatherTool;

@SpringBootTest
class WeatherApplicationTests {

	@Autowired
	private WeatherTool weatherTool;

	@Test
	void getWeatherTest() {
		var response = weatherTool.getWeather("Delhi India");
		System.out.println(response);

	}

}
