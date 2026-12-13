package org.gestion.devis.repository;

import org.gestion.devis.model.LigneService;
import org.springframework.data.r2dbc.repository.R2dbcRepository;
import reactor.core.publisher.Flux;

public interface LigneServiceRepository extends R2dbcRepository<LigneService, Long> {

    Flux<LigneService> findByVersionId(Long versionId);
}
