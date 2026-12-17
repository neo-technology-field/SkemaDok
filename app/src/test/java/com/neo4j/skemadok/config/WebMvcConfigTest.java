package com.neo4j.skemadok.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Proves the Jackson 2 schema converter is inserted before the framework's Jackson 3
 * converter while leaving the plain string converter in front of both.
 */
class WebMvcConfigTest {

    @Test
    void schemaConverterPrecedesTheFrameworkJsonConverterAndFollowsString() {
        var config = new WebMvcConfig(new ObjectMapper());
        var jaxbLike = new JsonOnlyConverter();
        var converters = new ArrayList<HttpMessageConverter<?>>();
        var strings = new StringHttpMessageConverter();
        converters.add(strings);
        converters.add(jaxbLike);

        config.extendMessageConverters(converters);

        assertEqualsIndex(converters, strings, 0);
        assertInstanceOf(MappingJackson2HttpMessageConverter.class, converters.get(1));
        assertSame(jaxbLike, converters.get(2));
    }

    private static void assertEqualsIndex(List<HttpMessageConverter<?>> converters,
                                         Object expected, int index) {
        assertSame(expected, converters.get(index));
        assertTrue(converters.size() >= 3);
    }

    private static final class JsonOnlyConverter implements HttpMessageConverter<Object> {

        @Override
        public boolean canRead(Class<?> clazz, MediaType mediaType) {
            return false;
        }

        @Override
        public boolean canWrite(Class<?> clazz, MediaType mediaType) {
            return false;
        }

        @Override
        public List<MediaType> getSupportedMediaTypes() {
            return List.of(MediaType.APPLICATION_JSON);
        }

        @Override
        public Object read(Class<?> clazz, org.springframework.http.HttpInputMessage inputMessage) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void write(Object object, MediaType contentType,
                          org.springframework.http.HttpOutputMessage outputMessage) {
            throw new UnsupportedOperationException();
        }
    }
}
