package com.umc.devine.infrastructure.fastapi;

import com.umc.devine.domain.embedding.service.command.EmbeddingCommandService;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.entity.ProjectEmbedding;
import com.umc.devine.domain.project.event.ProjectEmbeddingEvent;
import com.umc.devine.domain.project.repository.ProjectRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseCreator;
import org.springframework.web.client.RestClient;

import java.net.SocketTimeoutException;
import java.util.Collections;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** FastApiEmbeddingClient의 프로젝트 임베딩 응답 처리 검증 (FastAPI는 MockRestServiceServer로 대체) */
@ExtendWith(MockitoExtension.class)
class FastApiEmbeddingClientTest {

    private static final String FASTAPI_URL = "http://fastapi.test";
    private static final String EMBEDDING_URL = FASTAPI_URL + "/api/v1/embeddings/project";
    private static final Long PROJECT_ID = 1L;
    private static final String PROJECT_CONTENT = "저장된 프로젝트 소개";
    private static final String EVENT_CONTENT = "수정된 프로젝트 소개";

    @Mock
    private ProjectRepository projectRepository;
    @Mock
    private EmbeddingCommandService embeddingCommandService;

    private MockRestServiceServer server;
    private FastApiEmbeddingClient client;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(FASTAPI_URL);
        server = MockRestServiceServer.bindTo(builder).build();
        client = new FastApiEmbeddingClient(builder.build(), projectRepository, embeddingCommandService);
    }

    private static Project project() {
        return Project.builder().id(PROJECT_ID).content(PROJECT_CONTENT).build();
    }

    private static ProjectEmbeddingEvent event() {
        return ProjectEmbeddingEvent.builder().projectId(PROJECT_ID).content(EVENT_CONTENT).build();
    }

    private static ResponseCreator embeddingResponse(int vectorSize, Integer dimension) {
        String vector = String.join(",", Collections.nCopies(vectorSize, "0.5"));
        return withSuccess("{\"vector\":[" + vector + "],\"dimension\":" + dimension + "}", MediaType.APPLICATION_JSON);
    }

    @Test
    @DisplayName("1536차원 벡터를 받으면 이벤트의 본문으로 요청하고 임베딩을 저장한다")
    void validVector_savesEmbedding() {
        given(projectRepository.findById(PROJECT_ID)).willReturn(Optional.of(project()));
        server.expect(requestTo(EMBEDDING_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.text").value(EVENT_CONTENT))
                .andRespond(embeddingResponse(1536, 1536));

        client.handleProjectEmbeddingRequest(event());

        server.verify();
        ArgumentCaptor<float[]> vector = ArgumentCaptor.forClass(float[].class);
        then(embeddingCommandService).should().saveProjectEmbedding(eq(PROJECT_ID), vector.capture());
        assertThat(vector.getValue()).hasSize(1536).containsOnly(0.5f);
        then(embeddingCommandService).should(never()).saveProjectEmbeddingFailure(anyLong(), anyString());
    }

    static Stream<Arguments> failedResponses() {
        return Stream.of(
                Arguments.of("빈 응답", withSuccess(), "AI 서버 응답이 비어있습니다"),
                Arguments.of("벡터 없는 응답", withSuccess("{\"dimension\":1536}", MediaType.APPLICATION_JSON),
                        "AI 서버 응답이 비어있습니다"),
                Arguments.of("벡터 크기 불일치", embeddingResponse(768, null), "벡터 차원 불일치: expected=1536, actual=768"),
                Arguments.of("응답 dimension 불일치", embeddingResponse(1536, 768), "응답 dimension 불일치: expected=1536, actual=768"),
                Arguments.of("FastAPI 5xx 응답", withServerError(), "500"),
                Arguments.of("FastAPI 응답 시간 초과", withException(new SocketTimeoutException("Read timed out")), "Read timed out")
        );
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failedResponses")
    @DisplayName("응답이 비었거나 벡터 차원이 맞지 않거나 호출이 실패하면 실패 상태를 저장한다")
    void invalidResponse_savesFailure(String caseName, ResponseCreator response, String expectedError) {
        given(projectRepository.findById(PROJECT_ID)).willReturn(Optional.of(project()));
        server.expect(requestTo(EMBEDDING_URL)).andRespond(response);

        client.handleProjectEmbeddingRequest(event());

        server.verify();
        then(embeddingCommandService).should().saveProjectEmbeddingFailure(eq(PROJECT_ID), contains(expectedError));
        then(embeddingCommandService).should(never()).saveProjectEmbedding(anyLong(), any(float[].class));
    }

    @Test
    @DisplayName("프로젝트가 없으면 FastAPI에 요청하지 않고 아무것도 저장하지 않는다")
    void projectMissing_doesNothing() {
        given(projectRepository.findById(PROJECT_ID)).willReturn(Optional.empty());

        client.handleProjectEmbeddingRequest(event());

        server.verify();
        then(embeddingCommandService).shouldHaveNoInteractions();
    }

    @Test
    @DisplayName("재시도는 프로젝트에 저장된 본문으로 요청하고, 임베딩을 저장하면 true를 반환한다")
    void retry_success_returnsTrue() {
        server.expect(requestTo(EMBEDDING_URL))
                .andExpect(jsonPath("$.text").value(PROJECT_CONTENT))
                .andRespond(embeddingResponse(1536, 1536));

        boolean result = client.retryProjectEmbedding(ProjectEmbedding.builder().project(project()).build());

        assertThat(result).isTrue();
        then(embeddingCommandService).should().saveProjectEmbedding(eq(PROJECT_ID), any(float[].class));
    }

    @Test
    @DisplayName("재시도 중 FastAPI 호출이 실패하면 실패 상태를 저장하고 false를 반환한다")
    void retry_failure_returnsFalse() {
        server.expect(requestTo(EMBEDDING_URL)).andRespond(withServerError());

        boolean result = client.retryProjectEmbedding(ProjectEmbedding.builder().project(project()).build());

        assertThat(result).isFalse();
        then(embeddingCommandService).should().saveProjectEmbeddingFailure(eq(PROJECT_ID), anyString());
        then(embeddingCommandService).should(never()).saveProjectEmbedding(anyLong(), any(float[].class));
    }
}
