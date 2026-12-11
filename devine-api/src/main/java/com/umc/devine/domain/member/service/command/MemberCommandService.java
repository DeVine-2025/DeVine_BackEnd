package com.umc.devine.domain.member.service.command;

import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.techstack.dto.TechstackResDTO;
import com.umc.devine.global.dto.PagedResponse;
import com.umc.devine.global.security.ClerkPrincipal;

public interface MemberCommandService {
    MemberResDTO.SignupResultDTO signup(ClerkPrincipal principal, MemberReqDTO.SignupDTO dto);
    MemberResDTO.MemberProfileDTO updateMember(Member member, MemberReqDTO.UpdateMemberDTO dto);
    TechstackResDTO.DevTechstackListDTO addMemberTechstacks(Member member, MemberReqDTO.AddTechstackDTO dto);
    TechstackResDTO.DevTechstackListDTO removeMemberTechstacks(Member member, MemberReqDTO.RemoveTechstackDTO dto);

    /**
     * 회원 탈퇴(논리 삭제)를 처리합니다.
     * 테스트 코드에서 활성/비활성 상태에 따른 필터링 검증을 위해 사용됩니다.
     */
    void withdraw(Member member);

    /**
     * GitHub에서 레포지토리 목록을 가져와 DB에 저장하고, 페이지네이션된 결과를 반환합니다.
     * 이미 존재하는 레포는 description을 업데이트합니다.
     * GitHub 조회와 저장은 첫 페이지(page=1) 요청에서만 하고, 이후 페이지는 저장된 결과만 반환합니다.
     */
    PagedResponse<MemberResDTO.GitRepoDTO> syncGitHubRepositories(Member member, MemberReqDTO.GitRepoSyncDTO dto);

    /**
     * GitHub 연결 상태를 조회하고 회원의 GitHub username을 최신 값으로 맞춥니다.
     * 연결은 GitHub 토큰 기준이며, 연결이 끊겼으면 저장된 username을 비웁니다.
     */
    MemberResDTO.GithubLinkStatusDTO syncGithubLinkStatus(Member member);
}
