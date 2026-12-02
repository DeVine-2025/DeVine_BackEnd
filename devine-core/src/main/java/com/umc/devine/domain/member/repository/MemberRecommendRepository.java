package com.umc.devine.domain.member.repository;

import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.member.enums.DeveloperPosition;
import com.umc.devine.domain.techstack.enums.TechName;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

@Repository
@RequiredArgsConstructor
public class MemberRecommendRepository {

    private final EntityManager entityManager;

    /**
     * 프로젝트에 적합한 개발자를 복합 점수 기반으로 추천합니다.
     *
     * 복합 점수 (100점 만점):
     * 1. 리포트 유사도: 60점 - 프로젝트 임베딩 ↔ 개발자 리포트 임베딩 코사인 유사도 × 60
     * 2. 기술 스택 매칭: 20점 - (매칭 개수 / 프로젝트 요구 개수) × 20
     * 3. 도메인 일치도: 20점 - 기본 10점 + 도메인 일치 시 +10점
     *
     * 결과 Object[] 구조:
     * [0] member_id (Long)
     * [1] similarity_score (Double, 60점 만점)
     * [2] techstack_score (Double, 20점 만점)
     * [3] domain_score (Integer, 20점 만점)
     * [4] total_score (Double, 100점 만점)
     * [5] similarity_score_percent (Double, 100점 만점)
     * [6] techstack_score_percent (Double, 100점 만점)
     * [7] domain_match (Boolean)
     *
     * @param projectId 프로젝트 ID
     * @param limit 조회할 개발자 수
     * @param offset 시작 위치
     * @return 추천 개발자 목록 (점수 정보 포함)
     */
    public List<Object[]> findRecommendedDevelopers(Long projectId, Long currentMemberId, int limit, int offset) {
        return findRecommendedDevelopers(projectId, currentMemberId, DeveloperFilter.none(), limit, offset);
    }

    /**
     * 필터 조건을 만족하는 개발자 중에서 복합 점수 기반으로 추천합니다.
     * 필터는 점수 계산 전에 적용되므로 페이지와 총 개수도 필터 결과 기준입니다.
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> findRecommendedDevelopers(
            Long projectId, Long currentMemberId, DeveloperFilter filter, int limit, int offset) {
        Map<String, Object> params = new HashMap<>();
        params.put("projectId", projectId);
        params.put("currentMemberId", currentMemberId);
        params.put("limit", limit);
        params.put("offset", offset);

        String sql = """
            WITH project_open_positions AS (
                -- 프로젝트가 요구하는 모집 중인 포지션
                SELECT DISTINCT prm.req_mem_part AS position
                FROM project_requirement_member prm
                WHERE prm.project_id = :projectId
                  AND prm.current_count < prm.req_mem_num
            ),
            project_required_techstacks AS (
                -- 프로젝트가 요구하는 기술스택
                SELECT DISTINCT t.techstack_id, t.techstack_name
                FROM project_requirement_techstack prt
                JOIN project_requirement_member prm ON prt.project_requirement_member_id = prm.project_requirement_member_id
                JOIN techstack t ON prt.techstack_id = t.techstack_id
                WHERE prm.project_id = :projectId
            ),
            dev_latest_embedding AS (
                -- 각 개발자의 최신 성공 상태 리포트 임베딩
                SELECT DISTINCT ON (gru.member_id)
                    gru.member_id,
                    re.report_embedding_id,
                    re.embedding
                FROM report_embedding re
                JOIN dev_report dr ON re.dev_report_id = dr.dev_report_id
                JOIN git_repo_url gru ON dr.git_repo_id = gru.git_repo_id
                WHERE re.status = 'SUCCESS'
                  AND re.embedding IS NOT NULL
                ORDER BY gru.member_id, re.created_at DESC
            ),
            scores AS (
                SELECT
                    m.member_id,
                    -- 코사인 유사도 (프로젝트 ↔ 개발자 리포트)
                    GREATEST(0, 1 - (pe.embedding <=> dle.embedding)) AS cosine_sim,
                    -- 기술스택 매칭률
                    COALESCE(
                        (SELECT COUNT(DISTINCT dt.techstack_id)::float
                         FROM dev_techstack dt
                         WHERE dt.member_id = m.member_id
                           AND dt.techstack_id IN (SELECT techstack_id FROM project_required_techstacks)
                        ) / NULLIF(
                            (SELECT COUNT(*)::float FROM project_required_techstacks), 0
                        ), 0
                    ) AS techstack_ratio,
                    -- 도메인 일치 여부
                    EXISTS (
                        SELECT 1 FROM member_category mc
                        JOIN project p ON p.domain_id = mc.category_id
                        WHERE mc.member_id = m.member_id AND p.project_id = :projectId
                    ) AS domain_match
                FROM project_embedding pe
                JOIN project p ON pe.project_id = p.project_id
                JOIN dev_latest_embedding dle ON TRUE
                JOIN member m ON dle.member_id = m.member_id
                WHERE pe.project_id = :projectId
                  AND pe.status = 'SUCCESS'
                  AND m.disclosure = true
                  AND m.used = 'ACTIVE'
                  AND m.member_id != :currentMemberId
                  AND NOT EXISTS (SELECT 1 FROM member_block b
                      WHERE (b.blocker_id = :currentMemberId AND b.target_id = m.member_id)
                         OR (b.target_id = :currentMemberId AND b.blocker_id = m.member_id))
                  -- 개발자의 루트 포지션이 프로젝트 모집 포지션과 일치
                  AND EXISTS (
                    SELECT 1 FROM dev_techstack dt
                    JOIN techstack t ON dt.techstack_id = t.techstack_id
                    LEFT JOIN techstack root ON t.parent_stack = root.techstack_id
                    WHERE dt.member_id = m.member_id
                      AND (
                        (t.parent_stack IS NULL AND t.techstack_name IN (SELECT position FROM project_open_positions))
                        OR (root.parent_stack IS NULL AND root.techstack_name IN (SELECT position FROM project_open_positions))
                      )
                  )
            """ + buildFilterClause(filter, params) + """
            )
            SELECT
                member_id,
                cosine_sim * 60                                          AS similarity_score,
                techstack_ratio * 20                                     AS techstack_score,
                CASE WHEN domain_match THEN 20 ELSE 10 END               AS domain_score,
                cosine_sim * 60 + techstack_ratio * 20
                    + CASE WHEN domain_match THEN 20 ELSE 10 END         AS total_score,
                cosine_sim * 100                                         AS similarity_score_percent,
                techstack_ratio * 100                                    AS techstack_score_percent,
                domain_match
            FROM scores
            ORDER BY total_score DESC, member_id ASC
            LIMIT :limit OFFSET :offset
            """;

        Query query = entityManager.createNativeQuery(sql);
        params.forEach(query::setParameter);

        return query.getResultList();
    }

    /**
     * 프리뷰용 추천 개발자 조회 (offset 없음)
     */
    @SuppressWarnings("unchecked")
    public List<Object[]> findRecommendedDevelopersPreview(Long projectId, Long currentMemberId, int limit) {
        return findRecommendedDevelopers(projectId, currentMemberId, limit, 0);
    }

    /**
     * 벡터 검색으로 추천 가능한 개발자 총 수 조회
     */
    public long countRecommendedDevelopers(Long projectId, Long currentMemberId) {
        return countRecommendedDevelopers(projectId, currentMemberId, DeveloperFilter.none());
    }

    /**
     * 필터 조건을 만족하는 추천 가능한 개발자 총 수 조회
     */
    public long countRecommendedDevelopers(Long projectId, Long currentMemberId, DeveloperFilter filter) {
        Map<String, Object> params = new HashMap<>();
        params.put("projectId", projectId);
        params.put("currentMemberId", currentMemberId);

        String sql = """
            WITH project_open_positions AS (
                SELECT DISTINCT prm.req_mem_part AS position
                FROM project_requirement_member prm
                WHERE prm.project_id = :projectId
                  AND prm.current_count < prm.req_mem_num
            ),
            dev_latest_embedding AS (
                SELECT DISTINCT ON (gru.member_id)
                    gru.member_id,
                    re.report_embedding_id
                FROM report_embedding re
                JOIN dev_report dr ON re.dev_report_id = dr.dev_report_id
                JOIN git_repo_url gru ON dr.git_repo_id = gru.git_repo_id
                WHERE re.status = 'SUCCESS'
                  AND re.embedding IS NOT NULL
                ORDER BY gru.member_id, re.created_at DESC
            )
            SELECT COUNT(DISTINCT m.member_id)
            FROM project_embedding pe
            JOIN project p ON pe.project_id = p.project_id
            JOIN dev_latest_embedding dle ON TRUE
            JOIN member m ON dle.member_id = m.member_id
            WHERE pe.project_id = :projectId
              AND pe.status = 'SUCCESS'
              AND m.disclosure = true
              AND m.used = 'ACTIVE'
              AND m.member_id != :currentMemberId
                  AND NOT EXISTS (SELECT 1 FROM member_block b
                      WHERE (b.blocker_id = :currentMemberId AND b.target_id = m.member_id)
                         OR (b.target_id = :currentMemberId AND b.blocker_id = m.member_id))
              AND EXISTS (
                SELECT 1 FROM dev_techstack dt
                JOIN techstack t ON dt.techstack_id = t.techstack_id
                LEFT JOIN techstack root ON t.parent_stack = root.techstack_id
                WHERE dt.member_id = m.member_id
                  AND (
                    (t.parent_stack IS NULL AND t.techstack_name IN (SELECT position FROM project_open_positions))
                    OR (root.parent_stack IS NULL AND root.techstack_name IN (SELECT position FROM project_open_positions))
                  )
              )
            """ + buildFilterClause(filter, params);

        Query query = entityManager.createNativeQuery(sql);
        params.forEach(query::setParameter);

        return ((Number) query.getSingleResult()).longValue();
    }

    /**
     * 개발자의 매칭된 기술스택 목록 조회
     */
    @SuppressWarnings("unchecked")
    public List<String> findMatchedTechstacks(Long memberId, Long projectId) {
        Map<String, Object> params = new HashMap<>();
        params.put("memberId", memberId);
        params.put("projectId", projectId);

        String sql = """
            SELECT t.techstack_name
            FROM dev_techstack dt
            JOIN techstack t ON dt.techstack_id = t.techstack_id
            WHERE dt.member_id = :memberId
              AND dt.techstack_id IN (
                SELECT prt.techstack_id
                FROM project_requirement_techstack prt
                JOIN project_requirement_member prm ON prt.project_requirement_member_id = prm.project_requirement_member_id
                WHERE prm.project_id = :projectId
              )
            """;

        Query query = entityManager.createNativeQuery(sql);
        params.forEach(query::setParameter);

        return query.getResultList();
    }

    /**
     * 추천 개발자 필터 조건.
     * 같은 조건 안에서는 하나라도 일치하면 통과하고, 조건끼리는 모두 만족해야 합니다.
     * 비어 있는 조건은 적용하지 않습니다.
     *
     * @param categories 관심 도메인
     * @param techstackNames 보유 기술스택 이름
     * @param positions 포지션 (BACKEND, FRONTEND, INFRA). 보유 기술스택의 최상위 스택 기준
     */
    public record DeveloperFilter(
            List<CategoryGenre> categories,
            List<TechName> techstackNames,
            List<DeveloperPosition> positions
    ) {
        public static DeveloperFilter none() {
            return new DeveloperFilter(List.of(), List.of(), List.of());
        }
    }

    /**
     * 필터 조건을 추천 쿼리의 개발자 조건(m.member_id)에 덧붙일 SQL로 만듭니다.
     * 빈 목록을 IN 절에 넣으면 문법 오류가 나므로 값이 있는 조건만 추가합니다.
     */
    private String buildFilterClause(DeveloperFilter filter, Map<String, Object> params) {
        if (filter == null) {
            return "";
        }

        StringBuilder clause = new StringBuilder();

        if (hasValues(filter.categories())) {
            params.put("filterCategories", toNames(filter.categories()));
            clause.append("""
                  AND EXISTS (
                    SELECT 1 FROM member_category fmc
                    JOIN category fc ON fmc.category_id = fc.category_id
                    WHERE fmc.member_id = m.member_id
                      AND fc.genre IN (:filterCategories)
                  )
            """);
        }

        if (hasValues(filter.techstackNames())) {
            params.put("filterTechstackNames", toNames(filter.techstackNames()));
            clause.append("""
                  AND EXISTS (
                    SELECT 1 FROM dev_techstack fdt
                    JOIN techstack ft ON fdt.techstack_id = ft.techstack_id
                    WHERE fdt.member_id = m.member_id
                      AND ft.techstack_name IN (:filterTechstackNames)
                  )
            """);
        }

        if (hasValues(filter.positions())) {
            params.put("filterPositions", toNames(filter.positions()));
            // 모집 포지션 조건과 같은 기준: 루트 스택은 자기 이름, 하위 스택은 부모(루트) 이름으로 비교
            clause.append("""
                  AND EXISTS (
                    SELECT 1 FROM dev_techstack pdt
                    JOIN techstack pt ON pdt.techstack_id = pt.techstack_id
                    LEFT JOIN techstack proot ON pt.parent_stack = proot.techstack_id
                    WHERE pdt.member_id = m.member_id
                      AND (
                        (pt.parent_stack IS NULL AND pt.techstack_name IN (:filterPositions))
                        OR (proot.parent_stack IS NULL AND proot.techstack_name IN (:filterPositions))
                      )
                  )
            """);
        }

        return clause.toString();
    }

    // 빈 문자열 파라미터는 null 원소로 바인딩되므로 null만 있는 목록은 조건 없음으로 본다
    private static boolean hasValues(List<?> values) {
        return values != null && values.stream().anyMatch(Objects::nonNull);
    }

    private static List<String> toNames(List<? extends Enum<?>> values) {
        return values.stream().filter(Objects::nonNull).map(Enum::name).distinct().toList();
    }
}
