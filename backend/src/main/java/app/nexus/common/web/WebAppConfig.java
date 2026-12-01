package app.nexus.common.web;

import java.io.IOException;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * Serves the web app (built into the jar under {@code static/}) so any phone, TV or laptop on the network can open
 * {@code http://<server-pc>:8420}. Paths that are not a file (/movies, /title/12, /anime?root=2...) get index.html,
 * where the app's router takes over. Hashed assets are cached for a year; index.html is always revalidated so an
 * update shows up at once.
 */
@Configuration(proxyBeanMethods = false)
class WebAppConfig implements WebMvcConfigurer {

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**")
                .addResourceLocations("classpath:/static/assets/")
                .setCacheControl(CacheControl.maxAge(java.time.Duration.ofDays(365)).cachePublic().immutable());
        registry.addResourceHandler("/**")
                .addResourceLocations("classpath:/static/")
                .setCacheControl(CacheControl.noCache())
                .resourceChain(false)
                .addResolver(new PathResourceResolver() {
                    @Override
                    protected Resource getResource(String path, Resource location) throws IOException {
                        if (path.startsWith("api/")) {
                            return null;
                        }
                        Resource file = path.isEmpty() ? null : location.createRelative(path);
                        if (file != null && file.exists() && file.isReadable() && !path.endsWith("/")) {
                            return file;
                        }
                        // Unknown files (a typo'd /logo.png) are 404s; app routes have no file extension.
                        if (path.substring(path.lastIndexOf('/') + 1).contains(".")) {
                            return null;
                        }
                        Resource index = location.createRelative("index.html");
                        return index.exists() ? index : null;
                    }
                });
    }
}
