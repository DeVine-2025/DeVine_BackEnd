package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.infrastructure.clerk.ClerkApiClient;
import com.umc.devine.infrastructure.github.GitHubApiClient;
import com.umc.devine.support.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.support.HttpRequestWrapper;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;

/**
 * 실제 커밋 순서가 필요한 검증. 테스트 트랜잭션을 끄고 직접 커밋한다.
 * 운영에서는 @CurrentMember가 트랜잭션 밖에서 Member를 읽고(open-in-view=false라 DETACHED), 서비스는 트랜잭션 없이 외부 API를 호출한다.
 */
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class MemberGithubLinkStatusCommitTest extends IntegrationTestSupport {

    private static final String CLERK_ID = "clerk_github_commit";
    private static final String ACCOUNT_ID = "eac_github";

    @Autowired private MemberCommandService memberCommandService;
    @Autowired private MemberRepository memberRepository;
    @Autowired private PlatformTransactionManager txManager;
    @Autowired private RestClient restClient;
    @Autowired @Qualifier("externalApiRestClient") private RestClient externalApiRestClient;

    @MockitoBean private ClerkApiClient clerkApiClient;
    @MockitoBean private GitHubApiClient gitHubApiClient;

    private Long memberId;
    private final List<AutoCloseable> closeables = new CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        memberId = tx().execute(s -> memberRepository.save(Member.builder()
                .clerkId(CLERK_ID).name("커밋").nickname("githubCommitUser")
                .mainType(MemberMainType.DEVELOPER).disclosure(true).used(MemberStatus.ACTIVE)
                .githubUsername("old-name").build()).getId());
    }

    @AfterEach
    void tearDown() throws Exception {
        for (AutoCloseable c : closeables) c.close();
        tx().executeWithoutResult(s -> memberRepository.deleteById(memberId));
    }

    private TransactionTemplate tx() {
        return new TransactionTemplate(txManager);
    }

    /** /me/github 요청 하나를 재현: Member를 읽은 뒤(disclosure=true) 서비스 호출 */
    private String callStatusApi() {
        Member member = memberRepository.findById(memberId).orElseThrow();
        return memberCommandService.syncGithubLinkStatus(member).githubUsername();
    }

    private void anotherRequestSetsPrivate() {
        Thread t = new Thread(() -> tx().executeWithoutResult(s ->
                memberRepository.findById(memberId).orElseThrow().updateDisclosure(false)));
        t.start();
        try {
            t.join();
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    private Member reload() {
        return memberRepository.findById(memberId).orElseThrow();
    }

    @Test
    @DisplayName("username이 바뀌는 동안 커밋된 비공개 설정을 덮어쓰지 않는다")
    void usernameChange_doesNotOverwriteConcurrentDisclosure() {
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willAnswer(inv -> {
            anotherRequestSetsPrivate();
            return Optional.of(new ClerkApiClient.GitHubToken("tok", ACCOUNT_ID));
        });
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.of("new-name"));

        callStatusApi();

        Member saved = reload();
        assertThat(saved.getDisclosure()).isFalse();
        assertThat(saved.getGithubUsername()).isEqualTo("new-name");
    }

    @Test
    @DisplayName("연결 해제로 username을 비우는 동안 커밋된 비공개 설정을 덮어쓰지 않는다")
    void unlink_doesNotOverwriteConcurrentDisclosure() {
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willAnswer(inv -> {
            anotherRequestSetsPrivate();
            return Optional.empty();
        });

        callStatusApi();

        Member saved = reload();
        assertThat(saved.getDisclosure()).isFalse();
        assertThat(saved.getGithubUsername()).isNull();
    }

    @Test
    @DisplayName("GitHub /user가 응답하지 않아도 제한 시간 안에 저장된 username을 내려준다")
    void githubHangs_fallsBackToSavedUsernameWithinTimeout() throws Exception {
        int port = hangingServerPort();
        // 운영 RestClient 빈의 설정(타임아웃 포함)을 그대로 유지한 채 목적지만 로컬 서버로 바꾼다
        RestClient external = redirect(externalApiRestClient, port);
        GitHubApiClient real = new GitHubApiClient(redirect(restClient, port), external, timeout -> external, 10_000, 20_000);
        given(clerkApiClient.findGitHubToken(CLERK_ID)).willReturn(Optional.of(new ClerkApiClient.GitHubToken("tok", ACCOUNT_ID)));
        given(clerkApiClient.findGitHubUsername(CLERK_ID, ACCOUNT_ID)).willReturn(Optional.empty());
        given(gitHubApiClient.getUserInfo("tok")).willAnswer(inv -> real.getUserInfo("tok"));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        closeables.add(executor::shutdownNow);
        Future<String> result = executor.submit(this::callStatusApi);

        // external-api.read-timeout(테스트 0.5s, 운영 기본 10s) + 여유
        assertThat(result.get(15, TimeUnit.SECONDS)).isEqualTo("old-name");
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

    /** 연결은 받지만 응답하지 않는 서버 */
    private int hangingServerPort() throws IOException {
        ServerSocket ss = new ServerSocket(0);
        List<Socket> held = new CopyOnWriteArrayList<>();
        Thread t = new Thread(() -> {
            try {
                while (true) held.add(ss.accept());
            } catch (IOException ignored) {
            }
        });
        t.setDaemon(true);
        t.start();
        closeables.add(0, () -> {
            for (Socket s : held) s.close();
            ss.close();
        });
        return ss.getLocalPort();
    }
}
