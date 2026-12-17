package com.inspection.platform.route;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RouteRepository extends JpaRepository<RouteEntity, String> {
  @Query("""
      select new com.inspection.platform.route.RouteSummaryRow(
        r.id, r.name, r.mapId, r.status, r.checkpointsJson, r.createdAt, r.updatedAt,
        case when r.executorJson is null then false else true end
      )
      from RouteEntity r
      where (:status is null or r.status = :status)
        and (:mapId is null or r.mapId = :mapId)
        and (:published is null
          or (:published = true and exists (select v.id from RouteRevisionEntity v where v.routeId = r.id))
          or (:published = false and not exists (select v.id from RouteRevisionEntity v where v.routeId = r.id)))
        and (:updatedAfter is null or r.updatedAt >= :updatedAfter)
        and (:q is null or lower(r.name) like lower(concat('%', :q, '%')))
      """)
  Page<RouteSummaryRow> findSummaries(
      @Param("status") String status,
      @Param("updatedAfter") String updatedAfter,
      @Param("q") String q,
      @Param("mapId") String mapId,
      @Param("published") Boolean published,
      Pageable pageable);
}
