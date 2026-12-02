package com.umc.devine.domain.project.repository.querydsl;

import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.CaseBuilder;
import com.querydsl.core.types.dsl.NumberExpression;
import com.querydsl.jpa.impl.JPAQuery;
import com.querydsl.jpa.impl.JPAQueryFactory;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.entity.QProject;
import com.umc.devine.domain.project.enums.ProjectStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RequiredArgsConstructor
public class ProjectQueryDslImpl implements ProjectQueryDsl {

    private final JPAQueryFactory queryFactory;

    @Override
    public Page<Project> searchProjects(Predicate predicate, Pageable pageable) {
        QProject project = QProject.project;

        // count 쿼리 (FETCH JOIN 없이)
        long total = queryFactory
                .select(project.count())
                .from(project)
                .where(predicate)
                .fetchOne();

        // content 쿼리 (FETCH JOIN으로 N+1 방지)
        List<Project> content = queryFactory
                .selectFrom(project)
                .leftJoin(project.category).fetchJoin()
                .leftJoin(project.member).fetchJoin()
                .where(predicate)
                // 모집 중 → 진행 중 → 완료, 같은 상태 안에서는 최신순 (id는 페이지 경계에서 순서를 고정하는 용도)
                .orderBy(statusOrder(project).asc(), project.createdAt.desc(), project.id.desc())
                .offset(pageable.getOffset())
                .limit(pageable.getPageSize())
                .fetch();

        return new PageImpl<>(content, pageable, total);
    }

    // ProjectStatus.LISTABLE에 나열된 순서를 정렬 순위로 쓴다
    private NumberExpression<Integer> statusOrder(QProject project) {
        List<ProjectStatus> order = ProjectStatus.LISTABLE;
        CaseBuilder.Cases<Integer, NumberExpression<Integer>> cases =
                new CaseBuilder().when(project.status.eq(order.get(0))).then(0);
        for (int rank = 1; rank < order.size(); rank++) {
            cases = cases.when(project.status.eq(order.get(rank))).then(rank);
        }
        return cases.otherwise(order.size());
    }
}