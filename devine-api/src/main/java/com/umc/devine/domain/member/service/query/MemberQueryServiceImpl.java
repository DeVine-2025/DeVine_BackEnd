package com.umc.devine.domain.member.service.query;

import com.umc.devine.domain.member.repository.MemberBlockRepository;
import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.domain.category.entity.mapping.MemberCategory;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.MemberCategoryRepository;
import com.umc.devine.domain.member.converter.MemberConverter;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Contact;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.DeveloperPosition;
import com.umc.devine.domain.member.exception.MemberException;
import com.umc.devine.domain.member.exception.code.MemberErrorReason;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.repository.ContactRepository;
import com.umc.devine.domain.member.repository.GitRepoUrlRepository;
import com.umc.devine.domain.member.repository.MemberRecommendRepository;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.member.repository.TermsRepository;
import com.umc.devine.domain.report.repository.DevReportRepository;
import com.umc.devine.domain.member.entity.Terms;
import com.umc.devine.domain.project.dto.ProjectResDTO;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.exception.ProjectException;
import com.umc.devine.domain.project.exception.code.ProjectErrorReason;
import com.umc.devine.domain.project.repository.ProjectEmbeddingRepository;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.domain.project.service.query.ProjectQueryService;
import com.umc.devine.domain.techstack.converter.TechstackConverter;
import com.umc.devine.domain.techstack.dto.TechstackResDTO;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechName;
import com.umc.devine.domain.techstack.repository.DevTechstackRepository;
import com.umc.devine.global.dto.PagedResponse;
import com.umc.devine.global.enums.EmbeddingStatus;
import com.umc.devine.infrastructure.github.GitHubService;
import com.umc.devine.infrastructure.github.dto.GitHubContributionDTO;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberQueryServiceImpl implements MemberQueryService {

    private final MemberBlockRepository blockRepository;
    private final MemberRepository memberRepository;
    private final ProjectRepository projectRepository;
    private final DevTechstackRepository devTechstackRepository;
    private final MemberCategoryRepository memberCategoryRepository;
    private final ContactRepository contactRepository;
    private final TermsRepository termsRepository;
    private final GitHubService gitHubService;
    private final MemberRecommendRepository memberRecommendRepository;
    private final ProjectEmbeddingRepository projectEmbeddingRepository;
    private final ProjectQueryService projectQueryService;
    private final GitRepoUrlRepository gitRepoUrlRepository;
    private final DevReportRepository devReportRepository;

    @Override
    public MemberResDTO.TermsListDTO findAllTerms() {
        List<Terms> termsList = termsRepository.findAll();
        return MemberConverter.toTermsListDTO(termsList);
    }

    @Override
    public MemberResDTO.TermsDTO findTermById(Long id) {
        Terms terms = termsRepository.findById(id)
                .orElseThrow(() -> new MemberException(MemberErrorReason.TERMS_NOT_FOUND));
        return MemberConverter.toTermsDTO(terms);
    }

    @Override
    public MemberResDTO.MemberProfileDTO findMemberProfile(Member member) {
        List<MemberCategory> memberCategories = memberCategoryRepository.findAllByMemberWithCategory(member);
        List<Contact> contacts = contactRepository.findAllByMember(member);

        return MemberConverter.toOwnerProfileDTO(member, memberCategories, contacts);
    }

    @Override
    public TechstackResDTO.DevTechstackListDTO findMemberTechstacks(Member member) {
        List<DevTechstack> devTechstacks = devTechstackRepository.findAllByMemberWithTechstack(member);
        return TechstackConverter.toDevTechstackListDTO(devTechstacks);
    }

    @Override
    public TechstackResDTO.DevTechstackListDTO findTechstacksByNickname(Member viewer, String nickname) {
        Member member = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));

        if (viewer != null && blockRepository.existsBetween(viewer.getId(), member.getId())) {
            throw new MemberException(MemberErrorReason.NOT_FOUND);
        }
        if (!member.getDisclosure()) {
            throw new MemberException(MemberErrorReason.PROFILE_NOT_PUBLIC);
        }

        List<DevTechstack> devTechstacks = devTechstackRepository.findAllByMemberWithTechstack(member);
        return TechstackConverter.toDevTechstackListDTO(devTechstacks);
    }

    @Override
    public MemberResDTO.MemberProfileDTO findMemberByNickname(Member viewer, String nickname) {
        Member member = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));

        if (viewer != null && blockRepository.existsBetween(viewer.getId(), member.getId())) {
            throw new MemberException(MemberErrorReason.NOT_FOUND);
        }
        if (!member.getDisclosure()) {
            throw new MemberException(MemberErrorReason.PROFILE_NOT_PUBLIC);
        }

        List<MemberCategory> memberCategories = memberCategoryRepository.findAllByMemberWithCategory(member);
        List<Contact> contacts = contactRepository.findAllByMember(member);

        return MemberConverter.toOtherProfileDTO(member, memberCategories, contacts);
    }

    @Override
    public MemberResDTO.NicknameDuplicateDTO checkNicknameDuplicate(String nickname) {
        boolean isDuplicate = memberRepository.existsByNicknameInAnyStatus(nickname);
        return MemberResDTO.NicknameDuplicateDTO.builder()
                .nickname(nickname)
                .isDuplicate(isDuplicate)
                .build();
    }

    // DB를 쓰지 않고 외부 API(Clerk, GitHub)만 호출하므로 트랜잭션(DB 커넥션)을 잡지 않는다.
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public MemberResDTO.ContributionListDTO findMyContributions(Member member, LocalDate from, LocalDate to) {
        List<GitHubContributionDTO> githubContributions = gitHubService.getContributions(member.getClerkId(), from, to);

        List<MemberResDTO.ContributionDTO> contributions = githubContributions.stream()
                .map(gc -> MemberResDTO.ContributionDTO.builder()
                        .date(gc.getDate())
                        .count(gc.getContributionCount())
                        .build())
                .toList();

        return MemberResDTO.ContributionListDTO.builder()
                .contributionList(contributions)
                .build();
    }

    /**
     * 외부 API(Clerk, GitHub) 호출 동안 DB 커넥션을 잡지 않도록 트랜잭션 없이 실행한다(SUPPORTS).
     * 조회는 레포지토리 메서드 단위로 실행되고, username은 컬럼 단위 쿼리로 저장해 다른 컬럼을 덮어쓰지 않는다.
     */
    @Override
    @Transactional(propagation = Propagation.SUPPORTS)
    public MemberResDTO.ContributionListDTO findContributionsByNickname(Member viewer, String nickname, LocalDate from, LocalDate to) {
        Member member = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));

        if (viewer != null && blockRepository.existsBetween(viewer.getId(), member.getId())) {
            throw new MemberException(MemberErrorReason.NOT_FOUND);
        }
        if (!member.getDisclosure()) {
            throw new MemberException(MemberErrorReason.PROFILE_NOT_PUBLIC);
        }

        // GitHub username이 없으면 Clerk API로 조회 시도
        String githubUsername = member.getGithubUsername();
        if (githubUsername == null || githubUsername.isBlank()) {
            try {
                Map<String, Object> userInfo = gitHubService.getUserInfo(member.getClerkId());
                githubUsername = (String) userInfo.get("login");
            } catch (AuthException e) {
                // GitHub 연동이 안 되어 있을 때만 username 없음으로 응답. Clerk·GitHub 장애는 원래 오류 그대로 전달
                if (e.getReason() == AuthErrorReason.GITHUB_TOKEN_NOT_FOUND) {
                    throw new MemberException(MemberErrorReason.GITHUB_USERNAME_NOT_FOUND);
                }
                throw e;
            }
            if (githubUsername != null) {
                memberRepository.updateGithubUsername(member.getId(), githubUsername);
            }
        }

        List<GitHubContributionDTO> githubContributions = gitHubService.getContributionsByUsername(githubUsername, from, to);

        List<MemberResDTO.ContributionDTO> contributions = githubContributions.stream()
                .map(gc -> MemberResDTO.ContributionDTO.builder()
                        .date(gc.getDate())
                        .count(gc.getContributionCount())
                        .build())
                .toList();

        return MemberResDTO.ContributionListDTO.builder()
                .contributionList(contributions)
                .build();
    }

    @Override
    public PagedResponse<MemberResDTO.RecommendedDeveloperDTO> findRecommendedDevelopers(Member member, MemberReqDTO.RecommendDeveloperDTO dto) {
        // projectId가 없으면 빈 배열 반환
        if (dto.projectId() == null) {
            return PagedResponse.empty(dto.toPageable());
        }

        // 프로젝트 존재 및 소유자 확인
        Project project = projectRepository.findById(dto.projectId())
                .orElseThrow(() -> new ProjectException(ProjectErrorReason.PROJECT_NOT_FOUND));
        if (!project.isOwnedBy(member)) {
            throw new ProjectException(ProjectErrorReason.FORBIDDEN_PROJECT_ACCESS);
        }

        // 벡터 검색 가능한 경우에만 추천 결과 반환
        if (isVectorSearchAvailable(dto.projectId())) {
            MemberRecommendRepository.DeveloperFilter filter = new MemberRecommendRepository.DeveloperFilter(
                    toFilterValues(dto.categories()), toFilterValues(dto.techstackNames()), toFilterValues(dto.positions()));
            return executeVectorSearch(
                    dto.projectId(), member.getId(), filter,
                    dto.toPageable().getPageNumber(), dto.toPageable().getPageSize());
        }

        // 임베딩이 없으면 빈 배열 반환
        return PagedResponse.empty(dto.toPageable());
    }

    @Override
    public List<MemberResDTO.RecommendedDeveloperDTO> findRecommendedDevelopersPreview(Member member, Long projectId, int limit) {
        // projectId가 없으면 빈 배열 반환
        if (projectId == null) {
            return Collections.emptyList();
        }

        // 프로젝트 존재 및 소유자 확인
        Project project = projectRepository.findById(projectId)
                .orElseThrow(() -> new ProjectException(ProjectErrorReason.PROJECT_NOT_FOUND));
        if (!project.isOwnedBy(member)) {
            throw new ProjectException(ProjectErrorReason.FORBIDDEN_PROJECT_ACCESS);
        }

        // 벡터 검색 가능한 경우에만 추천 결과 반환
        if (isVectorSearchAvailable(projectId)) {
            return executeVectorSearchPreview(projectId, member.getId(), limit);
        }

        // 임베딩이 없으면 빈 배열 반환
        return Collections.emptyList();
    }

    /**
     * 벡터 검색 가능 여부 확인
     * embedding 컬럼을 직접 조회하지 않고 존재 여부만 확인
     */
    private boolean isVectorSearchAvailable(Long projectId) {
        try {
            return projectEmbeddingRepository.existsByProjectIdAndStatusAndEmbeddingIsNotNull(
                    projectId, EmbeddingStatus.SUCCESS);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 벡터 검색을 실행하여 추천 개발자 목록 반환 (페이지네이션 포함)
     * 필터는 쿼리 안에서 적용되므로 목록과 총 개수 모두 필터 결과 기준입니다.
     */
    private PagedResponse<MemberResDTO.RecommendedDeveloperDTO> executeVectorSearch(
            Long projectId, Long currentMemberId, MemberRecommendRepository.DeveloperFilter filter, int page, int size) {

        int offset = page * size;
        List<Object[]> results = memberRecommendRepository.findRecommendedDevelopers(
                projectId, currentMemberId, filter, size, offset);

        if (results.isEmpty()) {
            long totalCount = memberRecommendRepository.countRecommendedDevelopers(projectId, currentMemberId, filter);
            Page<MemberResDTO.RecommendedDeveloperDTO> emptyPage = new PageImpl<>(
                    Collections.emptyList(), PageRequest.of(page, size), totalCount);
            return PagedResponse.of(emptyPage, Collections.emptyList());
        }

        // 조회된 member ID 목록
        List<Long> memberIds = results.stream()
                .map(row -> ((Number) row[0]).longValue())
                .toList();

        // Member 엔티티 조회
        List<Member> members = memberRepository.findAllById(memberIds);
        Map<Long, Member> memberMap = members.stream()
                .collect(Collectors.toMap(Member::getId, m -> m));

        // N+1 방지: 카테고리, 기술스택 한 번에 조회
        List<MemberCategory> allMemberCategories = memberCategoryRepository.findAllByMemberInWithCategory(members);
        Map<Long, List<MemberCategory>> categoriesByMemberId = allMemberCategories.stream()
                .collect(Collectors.groupingBy(mc -> mc.getMember().getId()));

        List<DevTechstack> allDevTechstacks = devTechstackRepository.findAllByMemberInWithTechstack(members);
        Map<Long, List<DevTechstack>> techstacksByMemberId = allDevTechstacks.stream()
                .collect(Collectors.groupingBy(dt -> dt.getMember().getId()));

        // 결과 변환 (순서 유지)
        List<MemberResDTO.RecommendedDeveloperDTO> developerDTOs = results.stream()
                .map(row -> {
                    Long memberId = ((Number) row[0]).longValue();
                    Double totalScore = row[4] != null ? ((Number) row[4]).doubleValue() : null;
                    Double similarityPercent = row[5] != null ? ((Number) row[5]).doubleValue() : null;
                    Double techstackPercent = row[6] != null ? ((Number) row[6]).doubleValue() : null;
                    Boolean domainMatch = row[7] != null ? (Boolean) row[7] : false;

                    Member developer = memberMap.get(memberId);
                    if (developer == null) {
                        return null;
                    }

                    List<MemberCategory> memberCategories = categoriesByMemberId
                            .getOrDefault(memberId, Collections.emptyList());
                    List<DevTechstack> devTechstacks = techstacksByMemberId
                            .getOrDefault(memberId, Collections.emptyList());

                    // 매칭된 기술스택 조회
                    List<String> matchedTechstacks = memberRecommendRepository
                            .findMatchedTechstacks(memberId, projectId);

                    return MemberConverter.toRecommendedDeveloperDTO(
                            developer, memberCategories, devTechstacks,
                            totalScore, similarityPercent, techstackPercent,
                            domainMatch, matchedTechstacks
                    );
                })
                .filter(dto -> dto != null)
                .toList();

        long totalCount = memberRecommendRepository.countRecommendedDevelopers(projectId, currentMemberId, filter);
        Page<MemberResDTO.RecommendedDeveloperDTO> resultPage = new PageImpl<>(
                developerDTOs, PageRequest.of(page, size), totalCount);

        return PagedResponse.of(resultPage, developerDTOs);
    }

    /**
     * 벡터 검색을 실행하여 프리뷰용 추천 개발자 목록 반환
     */
    private List<MemberResDTO.RecommendedDeveloperDTO> executeVectorSearchPreview(Long projectId, Long currentMemberId, int limit) {
        List<Object[]> results = memberRecommendRepository.findRecommendedDevelopersPreview(projectId, currentMemberId, limit);

        if (results.isEmpty()) {
            return Collections.emptyList();
        }

        // 조회된 member ID 목록
        List<Long> memberIds = results.stream()
                .map(row -> ((Number) row[0]).longValue())
                .toList();

        // Member 엔티티 조회
        List<Member> members = memberRepository.findAllById(memberIds);
        Map<Long, Member> memberMap = members.stream()
                .collect(Collectors.toMap(Member::getId, m -> m));

        // N+1 방지: 카테고리, 기술스택 한 번에 조회
        List<MemberCategory> allMemberCategories = memberCategoryRepository.findAllByMemberInWithCategory(members);
        Map<Long, List<MemberCategory>> categoriesByMemberId = allMemberCategories.stream()
                .collect(Collectors.groupingBy(mc -> mc.getMember().getId()));

        List<DevTechstack> allDevTechstacks = devTechstackRepository.findAllByMemberInWithTechstack(members);
        Map<Long, List<DevTechstack>> techstacksByMemberId = allDevTechstacks.stream()
                .collect(Collectors.groupingBy(dt -> dt.getMember().getId()));

        // 결과 변환 (순서 유지)
        return results.stream()
                .map(row -> {
                    Long memberId = ((Number) row[0]).longValue();
                    Double totalScore = row[4] != null ? ((Number) row[4]).doubleValue() : null;
                    Double similarityPercent = row[5] != null ? ((Number) row[5]).doubleValue() : null;
                    Double techstackPercent = row[6] != null ? ((Number) row[6]).doubleValue() : null;
                    Boolean domainMatch = row[7] != null ? (Boolean) row[7] : false;

                    Member developer = memberMap.get(memberId);
                    if (developer == null) {
                        return null;
                    }

                    List<MemberCategory> memberCategories = categoriesByMemberId
                            .getOrDefault(memberId, Collections.emptyList());
                    List<DevTechstack> devTechstacks = techstacksByMemberId
                            .getOrDefault(memberId, Collections.emptyList());

                    // 매칭된 기술스택 조회
                    List<String> matchedTechstacks = memberRecommendRepository
                            .findMatchedTechstacks(memberId, projectId);

                    return MemberConverter.toRecommendedDeveloperDTO(
                            developer, memberCategories, devTechstacks,
                            totalScore, similarityPercent, techstackPercent,
                            domainMatch, matchedTechstacks
                    );
                })
                .filter(dto -> dto != null)
                .toList();
    }

    @Override
    public ProjectResDTO.MyProjectsRes findProjectsByNickname(Member viewer, String nickname, List<ProjectStatus> statuses, Pageable pageable) {
        Member member = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));

        if (viewer != null && blockRepository.existsBetween(viewer.getId(), member.getId())) {
            throw new MemberException(MemberErrorReason.NOT_FOUND);
        }
        if (!member.getDisclosure()) {
            throw new MemberException(MemberErrorReason.PROFILE_NOT_PUBLIC);
        }

        // 비회원도 볼 수 있는 공개 프로필이므로 비노출 프로젝트가 나가면 안 된다.
        return projectQueryService.getPublicProjectsOf(viewer, member, statuses, pageable);
    }

    @Override
    public PagedResponse<MemberResDTO.GitRepoDTO> findReposByNickname(Member viewer, String nickname, Pageable pageable) {
        Member member = memberRepository.findByNickname(nickname)
                .orElseThrow(() -> new MemberException(MemberErrorReason.NOT_FOUND));

        if (viewer != null && blockRepository.existsBetween(viewer.getId(), member.getId())) {
            throw new MemberException(MemberErrorReason.NOT_FOUND);
        }
        if (!member.getDisclosure()) {
            throw new MemberException(MemberErrorReason.PROFILE_NOT_PUBLIC);
        }

        Page<GitRepoUrl> repoPage = gitRepoUrlRepository.findAllByMemberOrderByCreatedAtDesc(member, pageable);

        List<Long> gitRepoIds = repoPage.getContent().stream()
                .map(GitRepoUrl::getId)
                .collect(Collectors.toList());
        Set<Long> repoIdsWithReport = gitRepoIds.isEmpty()
                ? Set.of()
                : new HashSet<>(devReportRepository.findActiveReportGitRepoIds(gitRepoIds));

        List<MemberResDTO.GitRepoDTO> repoDTOs = repoPage.getContent().stream()
                .map(repo -> MemberConverter.toGitRepoDTO(repo, repoIdsWithReport.contains(repo.getId())))
                .collect(Collectors.toList());

        return PagedResponse.of(repoPage, repoDTOs);
    }

    @Override
    public PagedResponse<MemberResDTO.MemberListItemDTO> searchDevelopers(Member viewer, MemberReqDTO.SearchDeveloperDTO request) {
        List<CategoryGenre> categories = toFilterValues(request.categories());
        List<TechName> techstackNames = toFilterValues(request.techstackNames());
        List<DeveloperPosition> positionValues = toFilterValues(request.positions());
        List<TechName> positions = positionValues == null
                ? null : positionValues.stream().map(DeveloperPosition::toTechName).toList();

        Page<Member> developerPage = memberRepository.findDevelopersByFilters(
                viewer != null ? viewer.getId() : null,
                categories,
                techstackNames,
                positions,
                request.toPageable()
        );

        List<Member> members = developerPage.getContent();
        if (members.isEmpty()) {
            return PagedResponse.of(developerPage, Collections.emptyList());
        }

        List<MemberCategory> allMemberCategories = memberCategoryRepository.findAllByMemberInWithCategory(members);
        Map<Long, List<MemberCategory>> categoriesByMemberId = allMemberCategories.stream()
                .collect(Collectors.groupingBy(mc -> mc.getMember().getId()));

        List<DevTechstack> allDevTechstacks = devTechstackRepository.findAllByMemberInWithTechstack(members);
        Map<Long, List<DevTechstack>> techstacksByMemberId = allDevTechstacks.stream()
                .collect(Collectors.groupingBy(dt -> dt.getMember().getId()));

        List<MemberResDTO.MemberListItemDTO> developerDTOs = members.stream()
                .map(member -> {
                    List<MemberCategory> memberCategories = categoriesByMemberId.getOrDefault(member.getId(), Collections.emptyList());
                    List<DevTechstack> devTechstacks = techstacksByMemberId.getOrDefault(member.getId(), Collections.emptyList());
                    return MemberConverter.toMemberListItemDTO(member, memberCategories, devTechstacks);
                })
                .collect(Collectors.toList());

        return PagedResponse.of(developerPage, developerDTOs);
    }

    /**
     * 필터 값 목록에서 null 원소를 제거한다. 빈 문자열 파라미터(?positions=)는 null 원소로 바인딩되므로
     * 추천과 탐색이 같은 규칙으로 동작하도록 서비스에서 먼저 거른다. 남은 값이 없으면 조건 없음(null)으로 본다.
     */
    private static <T> List<T> toFilterValues(List<T> values) {
        if (values == null) {
            return null;
        }
        List<T> filtered = values.stream().filter(Objects::nonNull).distinct().toList();
        return filtered.isEmpty() ? null : filtered;
    }
}
