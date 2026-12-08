package com.umc.devine.domain.project.controller;

import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.project.dto.matching.MatchingReqDTO;
import com.umc.devine.domain.project.dto.matching.MatchingResDTO;
import com.umc.devine.global.apiPayload.ApiResponse;
import com.umc.devine.global.security.CurrentMember;
import com.umc.devine.global.validation.annotation.ValidNickname;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Pageable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;

@Tag(name = "Matching", description = "프로젝트 매칭 관련 API")
public interface MatchingControllerDocs {

    @Operation(summary = "프로젝트 지원하기", description = "개발자가 PM의 프로젝트에 지원합니다. 지원할 파트를 선택해야 합니다. "
                    + "지원 메시지(content)는 필수이며 최대 500자입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "프로젝트 지원 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "잘못된 요청 (모집 중이 아닌 프로젝트, 본인 프로젝트 지원, 지원 메시지 누락·500자 초과 등)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "개발자만 지원 가능"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "프로젝트 또는 회원을 찾을 수 없음"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "이미 지원한 프로젝트")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> applyToProject(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "프로젝트 ID", required = true) @PathVariable Long projectId,
            @Valid @RequestBody MatchingReqDTO.ApplyReqDTO dto
    );

    @Operation(summary = "프로젝트 지원 파트 수정", description = "개발자가 지원한 프로젝트의 지원 파트를 수정합니다. PENDING 상태에서만 변경 가능합니다. "
                    + "파트만 변경하며 지원 시 저장한 메시지는 유지합니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "지원 파트 수정 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "이미 처리된 매칭"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "매칭 정보를 찾을 수 없음")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> updateApplication(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "프로젝트 ID", required = true) @PathVariable Long projectId,
            @Valid @RequestBody MatchingReqDTO.UpdateApplicationPartReqDTO dto
    );

    @Operation(summary = "프로젝트 지원 취소하기", description = "개발자가 지원했던 프로젝트에 대해 지원을 취소합니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "프로젝트 지원 취소 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "이미 처리된 매칭"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "권한 없음"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "매칭 정보를 찾을 수 없음")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> cancelApplication(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "프로젝트 ID", required = true) @PathVariable Long projectId
    );

    @Operation(summary = "지원 수락/거절", description = "PM이 자신의 프로젝트에 온 지원을 수락하거나 거절합니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "지원 응답 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "이미 처리된 매칭"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "PM만 응답 가능 또는 본인 프로젝트가 아님"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "매칭 정보를 찾을 수 없음 / 지원 매칭 정보를 찾을 수 없음")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> respondToApplication(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "매칭 ID", required = true) @PathVariable Long matchingId,
            @Valid @RequestBody MatchingReqDTO.DecisionReqDTO dto
    );

    @Operation(summary = "프로젝트 제안하기", description = "PM이 개발자에게 프로젝트를 제안합니다. 제안할 파트를 선택해야 합니다. "
                    + "제안 내용(content)은 필수이며 최대 500자입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "201", description = "프로젝트 제안 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "잘못된 요청 (모집 중이 아닌 프로젝트, 대상이 개발자가 아님, 제안 내용 누락·500자 초과 등)"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "PM만 제안 가능"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "프로젝트 또는 회원을 찾을 수 없음"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "이미 제안한 회원")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> proposeToMember(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "개발자 닉네임", required = true) @PathVariable @ValidNickname String nickname,
            @Valid @RequestBody MatchingReqDTO.ProposeReqDTO dto
    );

    @Operation(summary = "제안 수락/거절", description = "개발자가 PM으로부터 받은 프로젝트 제안을 수락하거나 거절합니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "제안 응답 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "이미 처리된 매칭"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "개발자만 응답 가능 또는 본인에게 온 제안이 아님"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "매칭 정보를 찾을 수 없음 / 제안 매칭 정보를 찾을 수 없음")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> respondToProposal(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "매칭 ID", required = true) @PathVariable Long matchingId,
            @Valid @RequestBody MatchingReqDTO.DecisionReqDTO dto
    );

    @Operation(summary = "보낸 제안 취소 (PM)", description = "PM이 보낸 제안 중 개발자가 아직 답하지 않은 제안을 취소합니다. 개발자에게 취소 알림이 갑니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "제안 취소 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "이미 처리된 매칭"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "본인 프로젝트의 제안이 아님"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "매칭 정보를 찾을 수 없음 / 제안 매칭 정보를 찾을 수 없음")
    })
    ApiResponse<MatchingResDTO.ProposeResDTO> cancelProposal(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "매칭 ID", required = true) @PathVariable Long matchingId
    );

    @Operation(summary = "PM - 제안한 개발자 목록", description = "PM이 프로젝트에 제안한 개발자 목록을 조회합니다. "
                    + "matchingMessage는 해당 건의 제안 메시지 원문입니다. (body는 개발자 한줄소개) "
                    + "개발자 프로필이 비공개면 프로필 정보만 가리고 part, partName, matchingMessage는 내려줍니다. "
                    + "차단 관계면 모두 null입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "PM만 조회 가능")
    })
    ApiResponse<MatchingResDTO.DevelopersRes> getProposedDevelopers(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(hidden = true) Pageable pageable
    );

    @Operation(summary = "PM - 개발자 지원 현황", description = "PM의 프로젝트에 지원한 개발자 목록을 조회합니다. "
                    + "matchingMessage는 해당 건의 지원 메시지 원문입니다. (body는 개발자 한줄소개) "
                    + "개발자 프로필이 비공개면 프로필 정보만 가리고 part, partName, matchingMessage는 내려줍니다. "
                    + "차단 관계면 모두 null입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "PM만 조회 가능")
    })
    ApiResponse<MatchingResDTO.DevelopersRes> getPmApplications(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(hidden = true) Pageable pageable
    );

    @Operation(summary = "개발자 - 받은 제안 목록", description = "개발자가 PM으로부터 받은 프로젝트 제안 목록을 조회합니다. "
                    + "part/partName은 해당 건에서 제안받은 파트, matchingMessage는 제안 메시지 원문입니다. "
                    + "(positions는 프로젝트 전체 모집 분야)")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "개발자만 조회 가능")
    })
    ApiResponse<MatchingResDTO.ProjectsRes> getReceivedProposals(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(hidden = true) Pageable pageable
    );

    @Operation(summary = "개발자 - 지원 중 목록", description = "개발자가 지원한 프로젝트 목록을 조회합니다. "
                    + "part/partName은 해당 건에서 지원한 파트, matchingMessage는 지원 메시지 원문입니다. "
                    + "(positions는 프로젝트 전체 모집 분야)")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "조회 성공"),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "개발자만 조회 가능")
    })
    ApiResponse<MatchingResDTO.ProjectsRes> getDeveloperApplications(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(hidden = true) Pageable pageable
    );


    @Operation(summary = "개발자 - 내 지원 상태 조회",
            description = "특정 프로젝트에 대한 본인의 지원 상태를 조회합니다. (APPLY 타입만) exists=false이면 지원하지 않은 상태입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "지원 상태 조회 성공"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "프로젝트를 찾을 수 없음"
            )
    })
    ApiResponse<MatchingResDTO.MatchingStatusRes> getMyApplyStatus(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "프로젝트 ID", required = true) @PathVariable Long projectId
    );

    @Operation(summary = "PM - 제안 상태 조회",
            description = "PM이 특정 개발자에게 제안한 상태를 조회합니다. (PROPOSE 타입만) exists=false이면 제안하지 않은 상태입니다.")
    @ApiResponses(value = {
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "200",
                    description = "제안 상태 조회 성공"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "403",
                    description = "본인 프로젝트만 조회 가능"
            ),
            @io.swagger.v3.oas.annotations.responses.ApiResponse(
                    responseCode = "404",
                    description = "프로젝트 또는 회원을 찾을 수 없음"
            )
    })
    ApiResponse<MatchingResDTO.MatchingStatusRes> getMyProposeStatus(
            @Parameter(hidden = true) @CurrentMember Member member,
            @Parameter(description = "프로젝트 ID", required = true) @PathVariable Long projectId,
            @Parameter(description = "대상 회원 닉네임", required = true) @PathVariable @ValidNickname String nickname
    );
}
