package com.umc.devine.domain.bookmark.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.umc.devine.domain.bookmark.entity.Bookmark;
import com.umc.devine.domain.bookmark.enums.BookmarkType;
import com.umc.devine.domain.bookmark.repository.BookmarkRepository;
import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.repository.CategoryRepository;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.enums.MemberMainType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.repository.MemberRepository;
import com.umc.devine.domain.project.entity.Project;
import com.umc.devine.domain.project.enums.DurationRange;
import com.umc.devine.domain.project.enums.ProjectField;
import com.umc.devine.domain.project.enums.ProjectMode;
import com.umc.devine.domain.project.enums.ProjectStatus;
import com.umc.devine.domain.project.repository.ProjectRepository;
import com.umc.devine.global.security.ClerkPrincipal;
import com.umc.devine.support.ControllerIntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 북마크 생성·삭제를 검증한다.
 * 개발자 북마크는 닉네임을 회원 ID로 바꿔 저장하고, 삭제는 본인 북마크만 허용해야 한다.
 */
class BookmarkCommandControllerTest extends ControllerIntegrationTestSupport {

    private static final String CREATE_URL = "/api/v1/bookmarks";
    private static final String DELETE_URL = "/api/v1/bookmarks/{bookmarkId}";

    @Autowired private MemberRepository memberRepository;
    @Autowired private ProjectRepository projectRepository;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private BookmarkRepository bookmarkRepository;
    @Autowired private EntityManager entityManager;
    @Autowired private ObjectMapper objectMapper;

    private Member me;
    private Member other;
    private Member developer;
    private Authentication myAuth;

    @BeforeEach
    void setUp() {
        me = saveMember("clerk_bm_me", "bmme", MemberMainType.PM);
        other = saveMember("clerk_bm_other", "bmother", MemberMainType.PM);
        developer = saveMember("clerk_bm_dev", "bmdev", MemberMainType.DEVELOPER);
        myAuth = authOf(me);
    }

    private Member saveMember(String clerkId, String nickname, MemberMainType type) {
        return memberRepository.save(Member.builder()
                .clerkId(clerkId).name(nickname).nickname(nickname)
                .mainType(type).disclosure(true).used(MemberStatus.ACTIVE)
                .build());
    }

    private Authentication authOf(Member member) {
        return new UsernamePasswordAuthenticationToken(
                new ClerkPrincipal(member.getClerkId(), null, null, null), null, List.of());
    }

    private Project saveProject(Member owner) {
        Category category = categoryRepository.findByGenre(CategoryGenre.ECOMMERCE).orElseThrow();
        return projectRepository.save(Project.builder()
                .name("북마크 테스트").content("소개").status(ProjectStatus.RECRUITING)
                .projectField(ProjectField.WEB).mode(ProjectMode.ONLINE)
                .durationRange(DurationRange.ONE_TO_THREE).location("온라인")
                .recruitmentDeadline(LocalDate.now().plusDays(10)).category(category).member(owner)
                .build());
    }

    private Bookmark saveBookmark(Member owner, BookmarkType type, Long targetId) {
        return bookmarkRepository.save(Bookmark.builder()
                .member(owner).targetType(type).targetId(targetId)
                .build());
    }

    private String json(String body) {
        return body.replace('\'', '"');
    }

    /**
     * 생성에 성공하면 응답의 bookmarkId를 돌려준다.
     * 성공 코드는 BOOKMARK201_1이지만 HTTP 상태는 200이다 (Swagger에는 201로 적혀 있다).
     */
    private long createBookmark(String body) throws Exception {
        String response = mockMvc.perform(post(CREATE_URL).with(authentication(myAuth))
                        .contentType(MediaType.APPLICATION_JSON).content(json(body)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("BOOKMARK201_1"))
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).path("result").path("bookmarkId").asLong();
    }

    private void flushAndClear() {
        entityManager.flush();
        entityManager.clear();
    }

    private List<Bookmark> bookmarksOf(Member owner) {
        flushAndClear();
        return bookmarkRepository.findAll().stream()
                .filter(bookmark -> bookmark.getMember().getId().equals(owner.getId()))
                .toList();
    }

    @Test
    @DisplayName("생성: 개발자 북마크는 닉네임으로 회원을 찾아 그 회원 ID로 저장한다")
    void create_developer_savesMemberIdFoundByNickname() throws Exception {
        long bookmarkId = createBookmark("{'targetType':'DEVELOPER','targetNickname':'bmdev'}");

        assertThat(bookmarksOf(me))
                .extracting(Bookmark::getId, Bookmark::getTargetType, Bookmark::getTargetId)
                .containsExactly(tuple(bookmarkId, BookmarkType.DEVELOPER, developer.getId()));
    }

    @Test
    @DisplayName("생성: 프로젝트 북마크는 targetId로 저장한다")
    void create_project_savesTargetId() throws Exception {
        Project project = saveProject(other);

        long bookmarkId = createBookmark("{'targetType':'PROJECT','targetId':" + project.getId() + "}");

        assertThat(bookmarksOf(me))
                .extracting(Bookmark::getId, Bookmark::getTargetType, Bookmark::getTargetId)
                .containsExactly(tuple(bookmarkId, BookmarkType.PROJECT, project.getId()));
    }

    @Test
    @DisplayName("생성: 자기 자신은 북마크할 수 없다")
    void create_self_returns400() throws Exception {
        mockMvc.perform(post(CREATE_URL).with(authentication(myAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'targetType':'DEVELOPER','targetNickname':'bmme'}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BOOKMARK400_3"));

        assertThat(bookmarksOf(me)).isEmpty();
    }

    @Test
    @DisplayName("생성: 없는 닉네임이면 회원을 찾을 수 없다는 404다")
    void create_unknownNickname_returns404() throws Exception {
        mockMvc.perform(post(CREATE_URL).with(authentication(myAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'targetType':'DEVELOPER','targetNickname':'bm-nobody'}")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("MEMBER404_1"));

        assertThat(bookmarksOf(me)).isEmpty();
    }

    @Test
    @DisplayName("생성: 이미 북마크한 대상이면 400이고 하나만 남는다")
    void create_duplicate_returns400() throws Exception {
        saveBookmark(me, BookmarkType.DEVELOPER, developer.getId());

        mockMvc.perform(post(CREATE_URL).with(authentication(myAuth))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json("{'targetType':'DEVELOPER','targetNickname':'bmdev'}")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BOOKMARK400_1"));

        assertThat(bookmarksOf(me)).hasSize(1);
    }

    @Test
    @DisplayName("삭제: 본인 북마크는 삭제된다")
    void delete_own_removesBookmark() throws Exception {
        Bookmark bookmark = saveBookmark(me, BookmarkType.DEVELOPER, developer.getId());

        mockMvc.perform(delete(DELETE_URL, bookmark.getId()).with(authentication(myAuth)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("BOOKMARK200_2"))
                .andExpect(jsonPath("$.result.bookmarkId").value(bookmark.getId()));

        flushAndClear();
        assertThat(bookmarkRepository.findById(bookmark.getId())).isEmpty();
    }

    @Test
    @DisplayName("삭제: 다른 회원의 북마크는 403이고 삭제되지 않는다")
    void delete_othersBookmark_returns403() throws Exception {
        Bookmark othersBookmark = saveBookmark(other, BookmarkType.DEVELOPER, developer.getId());

        mockMvc.perform(delete(DELETE_URL, othersBookmark.getId()).with(authentication(myAuth)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("BOOKMARK403_1"));

        flushAndClear();
        assertThat(bookmarkRepository.findById(othersBookmark.getId())).isPresent();
    }

    @Test
    @DisplayName("삭제: 없는 북마크 ID면 404다")
    void delete_unknownId_returns404() throws Exception {
        mockMvc.perform(delete(DELETE_URL, Long.MAX_VALUE).with(authentication(myAuth)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("BOOKMARK404_1"));
    }
}
