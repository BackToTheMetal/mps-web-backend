package org.mps.server.config;

import java.nio.file.Path;

import org.mps.server.model.BlockSnapshots;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.config.annotation.ContentNegotiationConfigurer;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfiguration implements WebMvcConfigurer {
    private final String webHome;

    public WebConfiguration(ServerProperties settings) {
        this.webHome = settings.editorWebHome() == null ? "" : settings.editorWebHome();
    }

    @Override
    public void configureContentNegotiation(ContentNegotiationConfigurer configurer) {
        configurer.ignoreAcceptHeader(true).defaultContentType(MediaType.APPLICATION_JSON);
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (webHome.isBlank()) {
            return;
        }
        registry.addResourceHandler("/index.html", "/editor.js", "/editor.css", "/merge.html", "/merge.js", "/merge.css").addResourceLocations(directory("editor"));
        registry.addResourceHandler("/common.js", "/base.css").addResourceLocations(directory("shared"));
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (!webHome.isBlank()) {
            registry.addViewController("/").setViewName("forward:/index.html");
        }
    }

    private String directory(String name) {
        final String uri = Path.of(webHome, name).toAbsolutePath().normalize().toUri().toString();
        return uri.endsWith("/") ? uri : uri + "/";
    }

    @Bean
    public WebServerFactoryCustomizer<TomcatServletWebServerFactory> encodedBranchNames() {
        return factory -> factory.addConnectorCustomizers(connector -> connector.setEncodedSolidusHandling("passthrough"));
    }

    @Bean
    public BlockSnapshots blockSnapshots(ServerProperties settings) {
        return new BlockSnapshots(settings.blockBytes());
    }
}
