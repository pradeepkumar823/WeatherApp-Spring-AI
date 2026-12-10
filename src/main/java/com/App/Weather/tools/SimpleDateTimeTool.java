package com.App.Weather.tools;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.context.i18n.LocaleContextHolder;

public class SimpleDateTimeTool {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    // information
    @Tool(description = "Get the current date and time in user zone")
    public String getCurrentDateTime() {
        this.logger.info("Tool Calling");
        this.logger.info("Get the current date and time in user zone.");
        return LocalDateTime.now()
                .atZone(LocaleContextHolder.getTimeZone().toZoneId())
                .toString();
    }

    // action tools: that i can take action
    @Tool(description = "Set the alarm for given time.")
    public void setAlarm(@ToolParam(description = "time in ISO-8601 format") String time) {
        var dateTime = LocalDateTime.parse(time, DateTimeFormatter.ISO_DATE_TIME);
        this.logger.info("Set the alarm for given time. {}", dateTime);
    }

}
