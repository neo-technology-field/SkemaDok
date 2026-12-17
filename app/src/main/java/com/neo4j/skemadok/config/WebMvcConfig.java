package com.neo4j.skemadok.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.List;

/**
 * Registers the Jackson 2 converter used by the schema HTTP boundary.
 *
 * <p>Spring Boot 4 installs Jackson 3 for framework JSON. The current schema tree, its
 * strict codec and the document records all belong to Jackson 2, so the schema converter
 * must run first. Mixing the two trees at the controller would either bypass the strict
 * codec or fail to bind the request body.
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    private final ObjectMapper objectMapper;

    public WebMvcConfig(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        var index = converters.size();
        for (int i = 0; i < converters.size(); i++) {
            if (converters.get(i).getSupportedMediaTypes().contains(MediaType.APPLICATION_JSON)) {
                index = i;
                break;
            }
        }
        converters.add(index, new MappingJackson2HttpMessageConverter(objectMapper));
    }
}
