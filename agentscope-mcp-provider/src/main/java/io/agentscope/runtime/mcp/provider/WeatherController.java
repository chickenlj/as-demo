package io.agentscope.runtime.mcp.provider;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

@RestController
@RequestMapping("/api/weather")
@Tag(name = "天气预报", description = "天气预报查询接口")
public class WeatherController {

    private final Random random = new Random();
    private final String[] weatherConditions = {"晴天", "多云", "阴天", "小雨", "中雨", "大雨", "雪", "雾"};
    private final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @GetMapping("/query")
    @Operation(summary = "查询天气预报（GET）", description = "通过GET方式查询指定城市的天气预报信息")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "查询成功",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = "{\"city\":\"北京\",\"condition\":\"晴天\",\"temperature\":25,\"humidity\":60,\"windSpeed\":10,\"queryTime\":\"2024-01-01 12:00:00\",\"message\":\"北京的天气：晴天，温度25°C，湿度60%，风速10 km/h\"}"))),
            @ApiResponse(responseCode = "400", description = "请求参数错误")
    })
    public Map<String, Object> queryWeather(
            @Parameter(description = "城市名称", required = true, example = "北京")
            @RequestParam String city) {
        Map<String, Object> response = new HashMap<>();
        
        // 模拟天气数据
        String condition = weatherConditions[random.nextInt(weatherConditions.length)];
        int temperature = random.nextInt(35) + 5; // 5-40度
        int humidity = random.nextInt(40) + 40; // 40-80%
        int windSpeed = random.nextInt(20) + 5; // 5-25 km/h
        
        response.put("city", city);
        response.put("condition", condition);
        response.put("temperature", temperature);
        response.put("humidity", humidity);
        response.put("windSpeed", windSpeed);
        response.put("queryTime", LocalDateTime.now().format(formatter));
        response.put("message", String.format("%s的天气：%s，温度%d°C，湿度%d%%，风速%d km/h", 
                city, condition, temperature, humidity, windSpeed));
        
        return response;
    }

    @PostMapping("/query")
    @Operation(summary = "查询天气预报（POST）", description = "通过POST方式查询指定城市的天气预报信息")
    @ApiResponses(value = {
            @ApiResponse(responseCode = "200", description = "查询成功",
                    content = @Content(mediaType = "application/json",
                            examples = @ExampleObject(value = "{\"city\":\"北京\",\"condition\":\"晴天\",\"temperature\":25,\"humidity\":60,\"windSpeed\":10,\"queryTime\":\"2024-01-01 12:00:00\",\"message\":\"北京的天气：晴天，温度25°C，湿度60%，风速10 km/h\"}"))),
            @ApiResponse(responseCode = "400", description = "城市名称不能为空")
    })
    public Map<String, Object> queryWeatherPost(
            @Parameter(description = "请求体，包含城市名称", required = true,
                    examples = @ExampleObject(value = "{\"city\":\"北京\"}"))
            @RequestBody Map<String, String> request) {
        String city = request.get("city");
        if (city == null || city.trim().isEmpty()) {
            Map<String, Object> error = new HashMap<>();
            error.put("error", "城市名称不能为空");
            return error;
        }
        return queryWeather(city);
    }
}

