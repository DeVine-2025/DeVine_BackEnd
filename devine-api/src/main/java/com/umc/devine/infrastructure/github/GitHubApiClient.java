package com.umc.devine.infrastructure.github;

import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.global.config.ExternalApiRestClientFactory;
import com.umc.devine.infrastructure.github.dto.GitHubContributionDTO;
import com.umc.devine.infrastructure.github.dto.GitHubRepositoryDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

@Slf4j
@Component
public class GitHubApiClient {

    private static final String GITHUB_API_BASE_URL = "https://api.github.com";

    private final RestClient restClient;
    private final RestClient externalApiRestClient;
    private final ExternalApiRestClientFactory externalApiRestClientFactory;
    private final Duration readTimeout;
    private final Duration repoFetchTimeout;
    private final LongSupplier nanoClock;

    @Autowired
    public GitHubApiClient(
            RestClient restClient,
            @Qualifier("externalApiRestClient") RestClient externalApiRestClient,
            ExternalApiRestClientFactory externalApiRestClientFactory,
            @Value("${external-api.read-timeout:10000}") long readTimeoutMillis,
            @Value("${external-api.github.repo-fetch-timeout:20000}") long repoFetchTimeoutMillis
    ) {
        this(restClient, externalApiRestClient, externalApiRestClientFactory,
                Duration.ofMillis(readTimeoutMillis), Duration.ofMillis(repoFetchTimeoutMillis), System::nanoTime);
    }

    /** 테스트에서 시간 흐름을 직접 제어할 때 사용 */
    GitHubApiClient(
            RestClient restClient,
            RestClient externalApiRestClient,
            ExternalApiRestClientFactory externalApiRestClientFactory,
            Duration readTimeout,
            Duration repoFetchTimeout,
            LongSupplier nanoClock
    ) {
        this.restClient = restClient;
        this.externalApiRestClient = externalApiRestClient;
        this.externalApiRestClientFactory = externalApiRestClientFactory;
        this.readTimeout = readTimeout;
        this.repoFetchTimeout = repoFetchTimeout;
        this.nanoClock = nanoClock;
    }

    /**
     * GitHub 사용자 정보 조회
     *
     * @param accessToken GitHub OAuth Access Token
     * @return 사용자 정보 Map
     * @throws AuthException 토큰이 철회·만료되어 GitHub이 401로 응답하면 GITHUB_TOKEN_NOT_FOUND, 그 외 실패는 GITHUB_API_ERROR
     */
    public Map<String, Object> getUserInfo(String accessToken) {
        String url = GITHUB_API_BASE_URL + "/user";

        try {
            // 응답이 없을 때 무한정 기다리지 않도록 read timeout이 있는 클라이언트 사용
            return externalApiRestClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    // 401은 토큰이 철회·만료된 경우라 GitHub 장애가 아니라 연동 정보 없음으로 본다
                    .onStatus(status -> status.value() == 401, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_TOKEN_NOT_FOUND);
                    })
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .body(new ParameterizedTypeReference<>() {});
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
        }
    }

    /**
     * GitHub 사용자의 모든 이메일 조회
     *
     * @param accessToken GitHub OAuth Access Token
     * @return 이메일 목록 (primary 이메일이 첫 번째)
     */
    @SuppressWarnings("unchecked")
    public List<String> getUserEmails(String accessToken) {
        String url = GITHUB_API_BASE_URL + "/user/emails";

        try {
            List<Map<String, Object>> emails = restClient.get()
                    .uri(url)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .body(new ParameterizedTypeReference<>() {});

            if (emails == null || emails.isEmpty()) {
                return List.of();
            }

            // primary 이메일을 첫 번째로 배치
            List<String> result = new ArrayList<>();
            String primaryEmail = null;

            for (Map<String, Object> emailInfo : emails) {
                String email = (String) emailInfo.get("email");
                if (email == null) continue;
                if (Boolean.TRUE.equals(emailInfo.get("primary"))) {
                    primaryEmail = email;
                } else {
                    result.add(email);
                }
            }

            if (primaryEmail != null) {
                result.add(0, primaryEmail);
            }

            return result;
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
        }
    }

    /**
     * GitHub 사용자의 모든 이메일 조회 (noreply 이메일 포함)
     *
     * @param accessToken GitHub OAuth Access Token
     * @return 중복 제거된 이메일 리스트 (primary 이메일이 첫 번째, noreply 포함)
     */
    public List<String> getAllAuthorEmails(String accessToken) {
        Map<String, Object> userInfo = getUserInfo(accessToken);
        String login = (String) userInfo.get("login");
        Object idObj = userInfo.get("id");
        String noreplyEmail = idObj + "+" + login + "@users.noreply.github.com";

        List<String> emails = getUserEmails(accessToken);

        Set<String> seen = new HashSet<>();
        List<String> result = new ArrayList<>();
        for (String email : emails) {
            if (seen.add(email.toLowerCase())) {
                result.add(email);
            }
        }
        if (seen.add(noreplyEmail.toLowerCase())) {
            result.add(noreplyEmail);
        }

        return result;
    }

    /**
     * GitHub Contributions (잔디) 데이터 조회
     * GraphQL API를 사용하여 사용자의 기여 활동 데이터를 조회
     *
     * @param accessToken GitHub OAuth Access Token
     * @param username GitHub 사용자명
     * @param from 시작 날짜, null이면 기본값 사용
     * @param to 종료 날짜, null이면 기본값 사용
     * @return 날짜별 기여 목록
     * @throws AuthException GitHub API 호출 실패 시
     */
    public List<GitHubContributionDTO> getContributions(String accessToken, String username, LocalDate from, LocalDate to) {
        if (username == null || username.isBlank()) {
            throw new AuthException(AuthErrorReason.GITHUB_USER_NOT_FOUND);
        }

        String url = GITHUB_API_BASE_URL + "/graphql";

        String dateParams = "";
        if (from != null && to != null) {
            dateParams = "(from: \"%s\", to: \"%s\")".formatted(
                    from.atStartOfDay().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT),
                    to.atTime(23, 59, 59).atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
            );
        } else if (from != null) {
            dateParams = "(from: \"%s\")".formatted(
                    from.atStartOfDay().atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
            );
        } else if (to != null) {
            dateParams = "(to: \"%s\")".formatted(
                    to.atTime(23, 59, 59).atOffset(ZoneOffset.UTC).format(DateTimeFormatter.ISO_INSTANT)
            );
        }

        String query = """
                query {
                  user(login: "%s") {
                    contributionsCollection%s {
                      contributionCalendar {
                        weeks {
                          contributionDays {
                            date
                            contributionCount
                          }
                        }
                      }
                    }
                  }
                }
                """.formatted(username, dateParams);

        Map<String, Object> requestBody = Map.of("query", query);

        try {
            // 응답이 없을 때 무한정 기다리지 않도록 read timeout이 있는 클라이언트 사용
            Map<String, Object> response = externalApiRestClient.post()
                    .uri(url)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .body(requestBody)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response1) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (request, response1) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .body(new ParameterizedTypeReference<>() {});

            return parseContributionsFromGraphQL(response);
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
        }
    }

    /**
     * GraphQL 응답에서 Contribution 데이터 파싱
     *
     * @param response GraphQL API 응답
     * @return 날짜별 기여 목록
     * @throws AuthException 존재하지 않는 사용자(GITHUB_USER_NOT_FOUND) 또는 응답 파싱 실패(GITHUB_API_ERROR)
     */
    @SuppressWarnings("unchecked")
    private List<GitHubContributionDTO> parseContributionsFromGraphQL(Map<String, Object> response) {
        Map<String, Object> user = Optional.ofNullable(response)
                .map(r -> (Map<String, Object>) r.get("data"))
                .map(data -> (Map<String, Object>) data.get("user"))
                .orElseThrow(() -> new AuthException(AuthErrorReason.GITHUB_USER_NOT_FOUND));

        List<Map<String, Object>> weeks = Optional.of(user)
                .map(u -> (Map<String, Object>) u.get("contributionsCollection"))
                .map(collection -> (Map<String, Object>) collection.get("contributionCalendar"))
                .map(calendar -> (List<Map<String, Object>>) calendar.get("weeks"))
                .orElseThrow(() -> new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        return parseWeeks(weeks);
    }

    /**
     * weeks 데이터에서 ContributionDTO 리스트 추출
     */
    @SuppressWarnings("unchecked")
    private List<GitHubContributionDTO> parseWeeks(List<Map<String, Object>> weeks) {
        List<GitHubContributionDTO> contributions = new ArrayList<>();

        for (Map<String, Object> week : weeks) {
            if (week == null) {
                continue;
            }

            List<Map<String, Object>> contributionDays = (List<Map<String, Object>>) week.get("contributionDays");
            if (contributionDays == null) {
                continue;
            }

            for (Map<String, Object> day : contributionDays) {
                if (day == null) {
                    continue;
                }

                String dateStr = (String) day.get("date");
                LocalDate date = (dateStr != null) ? LocalDate.parse(dateStr) : null;
                Integer count = (Integer) day.get("contributionCount");

                contributions.add(GitHubContributionDTO.builder()
                        .date(date)
                        .contributionCount(count)
                        .build());
            }
        }

        return contributions;
    }

    /**
     * 내가 소유한 레포 + 기여한 레포 목록 조회 (GraphQL API 사용)
     * - 내가 소유한 레포지토리 (ownerAffiliations: OWNER)
     * - 내가 커밋/PR로 기여한 레포지토리 (repositoriesContributedTo)
     *
     * 두 목록을 페이지 단위로 순차 조회하며, 전체 조회 시간은 external-api.github.repo-fetch-timeout을 넘지 않는다.
     * 제한 시간은 첫 요청 직전부터 재고 두 목록이 함께 쓴다. 넘으면 그때까지 조회한 레포를 버리고 실패한다. 마지막 페이지가 마감 뒤에 도착한 경우도 실패다.
     *
     * @param accessToken GitHub OAuth Access Token
     * @return 레포지토리 목록 (중복 제거됨)
     * @throws AuthException GitHub API 호출 실패 또는 전체 조회 제한 시간 초과 시 GITHUB_API_ERROR
     */
    public List<GitHubRepositoryDTO> getContributedRepositories(String accessToken) {
        String url = GITHUB_API_BASE_URL + "/graphql";
        long deadlineNanos = nanoClock.getAsLong() + repoFetchTimeout.toNanos();

        Set<String> seenUrls = new HashSet<>();
        List<GitHubRepositoryDTO> allRepositories = new ArrayList<>();

        // 1. 내가 소유한 레포 조회 (페이지네이션)
        String ownedCursor = null;
        do {
            String afterClause = ownedCursor != null ? ", after: \"%s\"".formatted(ownedCursor) : "";
            String query = """
                    query {
                      viewer {
                        repositories(first: 100, ownerAffiliations: [OWNER], orderBy: {field: CREATED_AT, direction: DESC}%s) {
                          pageInfo {
                            hasNextPage
                            endCursor
                          }
                          nodes {
                            name
                            url
                            description
                          }
                        }
                      }
                    }
                    """.formatted(afterClause);

            Map<String, Object> response = executeGraphQL(accessToken, url, query, deadlineNanos);
            ownedCursor = parseRepositoriesPage(response, "repositories", allRepositories, seenUrls);
        } while (ownedCursor != null);

        // 2. 내가 기여한 레포 조회 (페이지네이션)
        String contributedCursor = null;
        do {
            String afterClause = contributedCursor != null ? ", after: \"%s\"".formatted(contributedCursor) : "";
            String query = """
                    query {
                      viewer {
                        repositoriesContributedTo(first: 100, contributionTypes: [COMMIT, PULL_REQUEST], orderBy: {field: CREATED_AT, direction: DESC}%s) {
                          pageInfo {
                            hasNextPage
                            endCursor
                          }
                          nodes {
                            name
                            url
                            description
                          }
                        }
                      }
                    }
                    """.formatted(afterClause);

            Map<String, Object> response = executeGraphQL(accessToken, url, query, deadlineNanos);
            contributedCursor = parseRepositoriesPage(response, "repositoriesContributedTo", allRepositories, seenUrls);
        } while (contributedCursor != null);

        // 마지막 페이지가 마감 시각을 넘겨 도착했을 수 있으므로 반환 직전에 다시 확인한다
        remainingNanosOrThrow(deadlineNanos);

        return allRepositories;
    }

    /**
     * GraphQL 쿼리 실행
     *
     * @param deadlineNanos 전체 조회 마감 시각 (nanoClock 기준)
     */
    private Map<String, Object> executeGraphQL(String accessToken, String url, String query, long deadlineNanos) {
        Map<String, Object> requestBody = Map.of("query", query);

        try {
            return clientWithin(deadlineNanos).post()
                    .uri(url)
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Accept", "application/vnd.github+json")
                    .header("X-GitHub-Api-Version", "2022-11-28")
                    .body(requestBody)
                    .retrieve()
                    .onStatus(HttpStatusCode::is4xxClientError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .onStatus(HttpStatusCode::is5xxServerError, (request, response) -> {
                        throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
                    })
                    .body(new ParameterizedTypeReference<>() {});
        } catch (AuthException e) {
            throw e;
        } catch (Exception e) {
            // 남은 시간만큼 줄인 타임아웃으로 요청이 끝난 경우. 일반 GitHub 장애와 구분되도록 따로 남긴다
            if (nanoClock.getAsLong() - deadlineNanos >= 0) {
                log.warn("[GitHub 레포 조회] 전체 조회 제한 시간 초과: limit={}ms", repoFetchTimeout.toMillis(), e);
            }
            throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
        }
    }

    /**
     * 마감 시각까지 남은 시간 안에서만 응답을 기다리는 클라이언트를 고른다.
     * 남은 시간이 read timeout보다 짧으면 남은 시간만큼만 기다려, 마지막 요청이 마감 시각을 넘겨 대기하지 않게 한다.
     */
    private RestClient clientWithin(long deadlineNanos) {
        long remainingNanos = remainingNanosOrThrow(deadlineNanos);
        if (remainingNanos >= readTimeout.toNanos()) {
            return externalApiRestClient;
        }
        // 타임아웃은 ms 단위로 올림한다. 내림하면 남은 시간이 1ms 미만일 때 0이 되어 타임아웃으로 쓸 수 없다
        long timeoutMillis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNanos + 999_999));
        return externalApiRestClientFactory.withReadTimeout(Duration.ofMillis(timeoutMillis));
    }

    /**
     * 만료 여부는 ms로 내림하지 않고 나노초로 판정한다. 내림하면 마감 1ms 전에 끝난 조회도 초과로 처리된다.
     *
     * @return 마감 시각까지 남은 시간(ns, 1 이상)
     * @throws AuthException 마감 시각이 됐거나 지났으면 GITHUB_API_ERROR
     */
    private long remainingNanosOrThrow(long deadlineNanos) {
        long remainingNanos = deadlineNanos - nanoClock.getAsLong();
        if (remainingNanos <= 0) {
            log.warn("[GitHub 레포 조회] 전체 조회 제한 시간 초과: limit={}ms", repoFetchTimeout.toMillis());
            throw new AuthException(AuthErrorReason.GITHUB_API_ERROR);
        }
        return remainingNanos;
    }

    /**
     * GraphQL 응답에서 레포지토리 페이지 파싱
     *
     * @param response GraphQL 응답
     * @param fieldName 조회할 필드명 (repositories 또는 repositoriesContributedTo)
     * @param repositories 결과를 추가할 리스트
     * @param seenUrls 중복 확인용 Set
     * @return 다음 페이지 커서 (없으면 null)
     */
    @SuppressWarnings("unchecked")
    private String parseRepositoriesPage(Map<String, Object> response, String fieldName,
                                         List<GitHubRepositoryDTO> repositories, Set<String> seenUrls) {
        Map<String, Object> viewer = Optional.ofNullable(response)
                .map(r -> (Map<String, Object>) r.get("data"))
                .map(data -> (Map<String, Object>) data.get("viewer"))
                .orElseThrow(() -> new AuthException(AuthErrorReason.GITHUB_API_ERROR));

        Map<String, Object> reposData = (Map<String, Object>) viewer.get(fieldName);
        if (reposData == null) {
            return null;
        }

        List<Map<String, Object>> nodes = (List<Map<String, Object>>) reposData.get("nodes");
        if (nodes != null) {
            for (Map<String, Object> node : nodes) {
                if (node == null) continue;

                String url = (String) node.get("url");
                if (url != null && !seenUrls.contains(url)) {
                    seenUrls.add(url);
                    repositories.add(GitHubRepositoryDTO.builder()
                            .name((String) node.get("name"))
                            .htmlUrl(url)
                            .description((String) node.get("description"))
                            .build());
                }
            }
        }

        Map<String, Object> pageInfo = (Map<String, Object>) reposData.get("pageInfo");
        if (pageInfo != null && Boolean.TRUE.equals(pageInfo.get("hasNextPage"))) {
            return (String) pageInfo.get("endCursor");
        }

        return null;
    }

    public void revokeGrant(String clientId, String clientSecret, String accessToken) {
        String url = GITHUB_API_BASE_URL + "/applications/" + clientId + "/grant";
        String basic = Base64.getEncoder()
                .encodeToString((clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));

        externalApiRestClient.method(HttpMethod.DELETE)
                .uri(url)
                .header("Authorization", "Basic " + basic)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .body(Map.of("access_token", accessToken))
                .exchange((request, response) -> {
                    int status = response.getStatusCode().value();
                    if (response.getStatusCode().is2xxSuccessful() || status == 404 || status == 422) {
                        return null;
                    }
                    throw new IllegalStateException("GitHub 권한 회수 실패: HTTP " + status);
                });
    }
}
