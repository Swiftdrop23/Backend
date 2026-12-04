package swiftdrop.backend.common.error;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerExceptionResolver;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

import java.util.List;

/**
 * Registers {@link JsonApiErrorResolver} directly after Spring's @ExceptionHandler resolver.
 * The team's scoped *ApiErrors advices therefore always get the first chance to handle an
 * error; the JSON fallback only handles what they leave (Member 10).
 */
@Configuration
public class ApiErrorHandlingConfig implements WebMvcConfigurer {

    @Override
    public void extendHandlerExceptionResolvers(List<HandlerExceptionResolver> resolvers) {
        resolvers.add(positionAfterAdvices(resolvers), new JsonApiErrorResolver());
    }

    static int positionAfterAdvices(List<HandlerExceptionResolver> resolvers) {
        for (int i = 0; i < resolvers.size(); i++) {
            if (resolvers.get(i) instanceof ExceptionHandlerExceptionResolver) {
                return i + 1;
            }
        }
        return 0;
    }
}
