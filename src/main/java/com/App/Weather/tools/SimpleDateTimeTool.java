package com.App.Weather.tools;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.stereotype.Service;

@Service
public class SimpleDateTimeTool {

    private final Logger logger = LoggerFactory.getLogger(getClass());

    // information
    @Tool(description = "Get current local date and time.")
    public String getCurrentDateTime() {
        this.logger.info("[SimpleDateTimeTool] getCurrentDateTime called");
        return LocalDateTime.now()
                .atZone(LocaleContextHolder.getTimeZone().toZoneId())
                .toString();
    }

    // action tools: that i can take action
    @Tool(description = "Set an alarm for an ISO-8601 time.")
    public void setAlarm(@ToolParam(description = "ISO-8601 timestamp") String time) {
        var dateTime = LocalDateTime.parse(time, DateTimeFormatter.ISO_DATE_TIME);
        this.logger.info("[SimpleDateTimeTool] Alarm set for {}", dateTime);
    }

}
