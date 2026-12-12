package com.umc.devine.infrastructure.github;

import com.sun.net.httpserver.HttpServer;
import com.umc.devine.domain.auth.exception.AuthException;
import com.umc.devine.domain.auth.exception.code.AuthErrorReason;
import com.umc.devine.global.config.ExternalApiRestClientFactory;
import com.umc.devine.infrastructure.github.dto.GitHubRepositoryDTO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.support.HttpRequestWrapper;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** getContributedRepositories의 전체 조회 제한 시간 검증 */
@ExtendWith(OutputCaptureExtension.class)
class GitHubApiClientRepoFetchDeadlineTest {

    private static final String TIMEOUT_LOG = "전체 조회 제한 시간 초과";
    private static final String GRAPHQL_URL = "https://api.github.com/graphql";
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REPO_FETCH_TIMEOUT = Duration.ofSeconds(20);

    /** 테스트가 직접 흘려보내는 시간 */
    private final AtomicLong nowNanos = new AtomicLong(1_000_000L);
    /** 남은 시간이 read timeout보다 짧아 따로 요청된 타임아웃 */
    private final List<Duration> shortenedTimeouts = new ArrayList<>();

    private MockRestServiceServer server;
    private GitHubApiClient client;
    private HttpServer localServer;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder();
        server = MockRestServiceServer.bindTo(builder).build();
        RestClient restClient = builder.build();
        ExternalApiRestClientFactory factory = timeout -> {
            shortenedTimeouts.add(timeout);
            return restClient;
        };
        client = new GitHubApiClient(restClient, restClient, factory, READ_TIMEOUT, REPO_FETCH_TIMEOUT, nowNanos::get);
    }

    @AfterEach
    void tearDown() {
        if (localServer != null) {
            localServer.stop(0);
        }
    }

    @Test
    @DisplayName("제한 시간 안에 끝나면 소유 레포와 기여 레포를 모두 반환하고 기본 read timeout을 그대로 쓴다")
    void withinLimit_returnsAllRepositories() {
        expectOwned(after(Duration.ofSeconds(1), page("repositories", "owned-1", "cursor-1")));
        expectOwned(after(Duration.ofSeconds(1), page("repositories", "owned-2", null)));
        expectContributed(after(Duration.ofSeconds(1), page("repositoriesContributedTo", "contributed-1", null)));

        List<GitHubRepositoryDTO> repos = client.getContributedRepositories("token");

        assertThat(repos).extracting(GitHubRepositoryDTO::getName)
                .containsExactly("owned-1", "owned-2", "contributed-1");
        assertThat(shortenedTimeouts).isEmpty();
        server.verify();
    }

    @Test
    @DisplayName("남은 시간이 read timeout보다 짧으면 다음 페이지 요청은 남은 시간만큼만 기다린다")
    void remainingShorterThanReadTimeout_waitsOnlyRemaining() {
        expectOwned(after(Duration.ofSeconds(9), page("repositories", "owned-1", "cursor-1")));
        expectOwned(after(Duration.ofSeconds(10), page("repositories", "owned-2", "cursor-2")));
        // 19초 경과: 남은 1초만 기다려야 한다
        expectOwned(after(Duration.ofMillis(500), page("repositories", "owned-3", null)));
        // 19.5초 경과: 기여 레포 조회도 같은 마감 시각에서 남은 0.5초만 기다린다
        expectContributed(after(Duration.ofMillis(100), page("repositoriesContributedTo", "contributed-1", null)));

        List<GitHubRepositoryDTO> repos = client.getContributedRepositories("token");

        assertThat(repos).hasSize(4);
        assertThat(shortenedTimeouts).containsExactly(Duration.ofSeconds(1), Duration.ofMillis(500));
        server.verify();
    }

    @Test
    @DisplayName("소유 레포 조회에서 제한 시간을 다 쓰면 기여 레포는 요청하지 않고 GITHUB_API_ERROR로 실패한다")
    void ownedLoopUsesUpLimit_contributedLoopIsNotRequested() {
        expectOwned(after(Duration.ofSeconds(10), page("repositories", "owned-1", "cursor-1")));
        expectOwned(after(Duration.ofSeconds(10), page("repositories", "owned-2", null)));

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));

        // 기여 레포 요청이 나갔다면 예상하지 못한 요청으로 실패한다
        server.verify();
        assertThat(shortenedTimeouts).isEmpty();
    }

    @Test
    @DisplayName("페이지가 남아 있어도 제한 시간을 넘으면 다음 페이지를 요청하지 않고 GITHUB_API_ERROR로 실패한다")
    void limitExceededWithPagesLeft_fails() {
        expectOwned(after(Duration.ofSeconds(10), page("repositories", "owned-1", "cursor-1")));
        expectOwned(after(Duration.ofSeconds(10).plusMillis(1), page("repositories", "owned-2", "cursor-2")));

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));

        server.verify();
    }

    @Test
    @DisplayName("마지막 기여 레포 페이지가 마감 시각을 넘겨 도착하면 결과를 반환하지 않고 GITHUB_API_ERROR로 실패한다")
    void lastContributedPageArrivesAfterLimit_fails() {
        expectOwned(after(Duration.ofSeconds(19), page("repositories", "owned-1", null)));
        expectContributed(after(Duration.ofMillis(1_001), page("repositoriesContributedTo", "contributed-1", null)));

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));

        server.verify();
    }

    @Test
    @DisplayName("마지막 기여 레포 페이지가 마감 직전에 도착하면 성공한다")
    void lastContributedPageArrivesJustBeforeLimit_succeeds() {
        expectOwned(after(Duration.ofSeconds(19), page("repositories", "owned-1", null)));
        expectContributed(after(Duration.ofMillis(999), page("repositoriesContributedTo", "contributed-1", null)));

        assertThat(client.getContributedRepositories("token")).hasSize(2);
        server.verify();
    }

    @Test
    @DisplayName("마지막 페이지가 마감 1ms 미만 전에 도착해도 마감 전이므로 성공한다")
    void lastPageArrivesLessThanOneMillisBeforeLimit_succeeds() {
        expectOwned(after(Duration.ofSeconds(19), page("repositories", "owned-1", null)));
        // 19.9995초에 완료: 남은 시간 0.5ms
        expectContributed(after(Duration.ofNanos(999_500_000L), page("repositoriesContributedTo", "contributed-1", null)));

        assertThat(client.getContributedRepositories("token")).hasSize(2);
        server.verify();
    }

    @Test
    @DisplayName("마지막 페이지가 정확히 마감 시각에 도착하면 GITHUB_API_ERROR로 실패한다")
    void lastPageArrivesExactlyAtLimit_fails() {
        expectOwned(after(Duration.ofSeconds(19), page("repositories", "owned-1", null)));
        expectContributed(after(Duration.ofSeconds(1), page("repositoriesContributedTo", "contributed-1", null)));

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));
        server.verify();
    }

    @Test
    @DisplayName("남은 시간이 1ms 미만일 때 시작하는 요청은 1ms로 올림한 타임아웃으로 나간다")
    void remainingLessThanOneMillis_requestUsesOneMillisTimeout() {
        expectOwned(after(Duration.ofNanos(19_999_500_000L), page("repositories", "owned-1", null)));
        expectContributed(after(Duration.ofNanos(100_000L), page("repositoriesContributedTo", "contributed-1", null)));

        assertThat(client.getContributedRepositories("token")).hasSize(2);
        assertThat(shortenedTimeouts).containsExactly(Duration.ofMillis(1));
        server.verify();
    }

    @Test
    @DisplayName("제한 시간 안에 GitHub이 오류로 응답한 경우는 시간 초과 로그를 남기지 않는다")
    void githubErrorWithinLimit_doesNotLogTimeout(CapturedOutput output) {
        server.expect(requestTo(GRAPHQL_URL)).andRespond(request -> {
            nowNanos.addAndGet(Duration.ofSeconds(1).toNanos());
            return withStatus(HttpStatus.INTERNAL_SERVER_ERROR).createResponse(request);
        });

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));

        assertThat(output.getOut()).doesNotContain(TIMEOUT_LOG);
    }

    @Test
    @DisplayName("마감을 넘긴 시점에 요청이 실패로 끝나면 시간 초과 로그를 남긴다")
    void requestFailsAfterLimit_logsTimeout(CapturedOutput output) {
        expectOwned(after(Duration.ofSeconds(19), page("repositories", "owned-1", "cursor-1")));
        // 남은 1초만 기다리다 타임아웃으로 끝난 상황
        server.expect(requestTo(GRAPHQL_URL)).andRespond(request -> {
            nowNanos.addAndGet(Duration.ofSeconds(1).toNanos());
            throw new java.net.http.HttpTimeoutException("request timed out");
        });

        assertThatThrownBy(() -> client.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));

        assertThat(output.getOut()).contains(TIMEOUT_LOG);
    }

    @Test
    @DisplayName("응답이 멈춘 페이지가 있어도 실제 대기 시간은 전체 제한 시간을 크게 넘지 않는다")
    void hangingPage_realWaitIsBoundedByLimit(CapturedOutput output) throws Exception {
        AtomicInteger requests = new AtomicInteger();
        localServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        localServer.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        localServer.createContext("/graphql", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (requests.incrementAndGet() > 1) {
                // 두 번째 페이지부터는 응답하지 않는다
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            byte[] body = page("repositories", "owned", "cursor").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        localServer.start();
        int port = localServer.getAddress().getPort();

        // 운영과 같은 구현으로 만든 클라이언트. read timeout(10초)이 전체 제한(1초)보다 길다
        ExternalApiRestClientFactory jdkFactory = ExternalApiRestClientFactory.jdk(Duration.ofSeconds(3));
        ExternalApiRestClientFactory toLocal = timeout -> redirect(jdkFactory.withReadTimeout(timeout), port);
        RestClient defaultClient = toLocal.withReadTimeout(READ_TIMEOUT);
        GitHubApiClient real = new GitHubApiClient(
                defaultClient, defaultClient, toLocal, READ_TIMEOUT.toMillis(), 1_000);

        long startedAt = System.nanoTime();
        assertThatThrownBy(() -> real.getContributedRepositories("token"))
                .isInstanceOfSatisfying(AuthException.class,
                        e -> assertThat(e.getReason()).isEqualTo(AuthErrorReason.GITHUB_API_ERROR));
        Duration elapsed = Duration.ofNanos(System.nanoTime() - startedAt);

        assertThat(requests.get()).isEqualTo(2);
        assertThat(elapsed).isLessThan(Duration.ofSeconds(5));
        // 줄인 타임아웃으로 요청이 끝난 경우에도 시간 초과였음을 로그로 구분할 수 있다
        assertThat(output.getOut()).contains(TIMEOUT_LOG);
    }

    private void expectOwned(ResponseCreator response) {
        server.expect(requestTo(GRAPHQL_URL))
                .andExpect(content().string(containsString("ownerAffiliations")))
                .andRespond(response);
    }

    private void expectContributed(ResponseCreator response) {
        server.expect(requestTo(GRAPHQL_URL))
                .andExpect(content().string(containsString("repositoriesContributedTo")))
                .andRespond(response);
    }

    /** 응답이 오기까지 걸린 시간만큼 시계를 앞으로 돌린다 */
    private ResponseCreator after(Duration elapsed, String body) {
        return request -> {
            nowNanos.addAndGet(elapsed.toNanos());
            return withSuccess(body, MediaType.APPLICATION_JSON).createResponse(request);
        };
    }

    private String page(String field, String repoName, String nextCursor) {
        String pageInfo = nextCursor == null
                ? "{\"hasNextPage\":false,\"endCursor\":null}"
                : "{\"hasNextPage\":true,\"endCursor\":\"" + nextCursor + "\"}";
        return "{\"data\":{\"viewer\":{\"" + field + "\":{\"pageInfo\":" + pageInfo
                + ",\"nodes\":[{\"name\":\"" + repoName + "\",\"url\":\"https://github.com/me/" + repoName
                + "\",\"description\":null}]}}}}";
    }

    private RestClient redirect(RestClient original, int port) {
        ClientHttpRequestInterceptor toLocal = (request, body, execution) -> {
            URI local = URI.create("http://127.0.0.1:" + port + request.getURI().getRawPath());
            return execution.execute(new HttpRequestWrapper(request) {
                @Override
                public URI getURI() {
                    return local;
                }
            }, body);
        };
        return original.mutate().requestInterceptor(toLocal).build();
    }
}
