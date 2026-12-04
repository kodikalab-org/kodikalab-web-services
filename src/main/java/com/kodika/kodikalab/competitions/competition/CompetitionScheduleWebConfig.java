package com.kodika.kodikalab.competitions.competition;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Pone al día los estados antes de cualquier petición, salvo las de autenticación: listados, clasificación, envíos,
 * resultados oficiales, reportes y asistente leen así el mismo estado ya guardado.
 */
@Configuration
public class CompetitionScheduleWebConfig implements WebMvcConfigurer {
    private static final Logger log = LoggerFactory.getLogger(CompetitionScheduleWebConfig.class);

    private final ObjectProvider<CompetitionSchedule> schedule;

    public CompetitionScheduleWebConfig(ObjectProvider<CompetitionSchedule> schedule) {
        this.schedule = schedule;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                apply();
                return true;
            }
        }).excludePathPatterns("/auth/**", "/error");
    }

    /** Un fallo aquí no sustituye la respuesta de la petición, que informa sus propios errores. */
    private void apply() {
        try {
            schedule.ifAvailable(CompetitionSchedule::apply);
        } catch (RuntimeException failure) {
            log.warn("The competition schedule could not be applied: {}", failure.getClass().getName());
            log.debug("Competition schedule failure", failure);
        }
    }
}
