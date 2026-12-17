package com.neo4j.skemadok.generator;

import freemarker.ext.beans.ZeroArgumentNonVoidMethodPolicy;
import freemarker.template.Configuration;
import freemarker.template.DefaultObjectWrapperBuilder;
import freemarker.template.Template;
import freemarker.template.TemplateExceptionHandler;
import org.springframework.stereotype.Component;

import java.io.StringWriter;
import java.util.Map;

/**
 * Thin wrapper around a Freemarker configuration for the classpath templates.
 *
 * <p>Templates live under {@code src/main/resources/templates/generator/} and are loaded
 * relative to that root. The object wrapper is configured for Java records, so a template
 * can read {@code label.statistics.nodeCount} as a property while the model keeps its
 * immutable record shape. Only the core Freemarker library is used, so no Spring MVC view
 * resolver is registered.
 */
@Component
public class FreemarkerRenderer {

    private final Configuration config;

    FreemarkerRenderer() {
        var wrapperBuilder = new DefaultObjectWrapperBuilder(Configuration.VERSION_2_3_34);
        wrapperBuilder.setRecordZeroArgumentNonVoidMethodPolicy(
                ZeroArgumentNonVoidMethodPolicy
                        .BOTH_METHOD_AND_PROPERTY_UNLESS_BEAN_PROPERTY_READ_METHOD);
        var wrapper = wrapperBuilder.build();

        var cfg = new Configuration(Configuration.VERSION_2_3_34);
        cfg.setClassLoaderForTemplateLoading(getClass().getClassLoader(), "templates/generator");
        cfg.setDefaultEncoding("UTF-8");
        cfg.setTemplateExceptionHandler(TemplateExceptionHandler.RETHROW_HANDLER);
        cfg.setLogTemplateExceptions(false);
        cfg.setWrapUncheckedExceptions(true);
        cfg.setFallbackOnNullLoopVariable(false);
        cfg.setObjectWrapper(wrapper);
        this.config = cfg;
    }

    /**
     * Renders the named template with the provided model and returns the result as a string.
     * The path is relative to {@code templates/generator/}, for example
     * {@code "asciidoc/label.ftl"}.
     *
     * @throws IllegalStateException if Freemarker fails to load or process the template
     */
    public String render(String templatePath, Map<String, Object> model) {
        try {
            Template template = config.getTemplate(templatePath);
            var writer = new StringWriter();
            template.process(model, writer);
            return writer.toString();
        } catch (Exception e) {
            throw new IllegalStateException("Failed to render template: " + templatePath, e);
        }
    }
}
