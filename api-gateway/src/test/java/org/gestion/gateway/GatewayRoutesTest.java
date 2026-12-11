package org.gestion.gateway;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cloud.gateway.route.Route;
import org.springframework.cloud.gateway.route.RouteLocator;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Chaque préfixe /api/... est routé vers le bon service, découvert par Eureka (lb://). */
// Eureka désactivé : le client de découverte « simple » reste actif, sans aucune instance
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = "eureka.client.enabled=false")
class GatewayRoutesTest {

    @Autowired
    private RouteLocator routeLocator;

    @Test
    void quatreRoutesVersLesServicesParEureka() {
        Map<String, String> routes = routeLocator.getRoutes()
                .collectMap(Route::getId, route -> route.getUri().toString())
                .block();

        assertThat(routes).containsExactlyInAnyOrderEntriesOf(Map.of(
                "product-service", "lb://product-service",
                "commande-service", "lb://commande-service",
                "client-service", "lb://client-service",
                "devis-service", "lb://devis-service"));
    }
}
