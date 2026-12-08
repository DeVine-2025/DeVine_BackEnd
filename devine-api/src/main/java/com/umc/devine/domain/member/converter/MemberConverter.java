package com.umc.devine.domain.member.converter;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.umc.devine.domain.category.entity.Category;
import com.umc.devine.domain.category.enums.CategoryGenre;
import com.umc.devine.domain.category.entity.mapping.MemberCategory;
import com.umc.devine.domain.member.dto.MemberReqDTO;
import com.umc.devine.domain.member.dto.MemberResDTO;
import com.umc.devine.domain.member.entity.Contact;
import com.umc.devine.domain.member.entity.GitRepoUrl;
import com.umc.devine.domain.member.entity.Member;
import com.umc.devine.domain.member.entity.MemberAgreement;
import com.umc.devine.domain.member.entity.Terms;
import com.umc.devine.global.util.GitUrlParser;
import com.umc.devine.domain.member.enums.DeveloperPosition;
import com.umc.devine.domain.member.enums.ContactType;
import com.umc.devine.domain.member.enums.MemberStatus;
import com.umc.devine.domain.member.exception.MemberException;
import com.umc.devine.domain.member.exception.code.MemberErrorReason;
import com.umc.devine.domain.techstack.entity.Techstack;
import com.umc.devine.domain.techstack.entity.mapping.DevTechstack;
import com.umc.devine.domain.techstack.enums.TechName;
import com.umc.devine.domain.techstack.enums.TechstackSource;
import com.umc.devine.global.security.ClerkPrincipal;

public class MemberConverter {

    // 포지션 필터 허용값(DeveloperPosition)과 같은 기준
    private static final Set<TechName> POSITIONS = Arrays.stream(DeveloperPosition.values())
            .map(DeveloperPosition::toTechName)
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(TechName.class)));

    //회원가입 관련 Converter

    public static Member toMember(MemberReqDTO.SignupDTO dto, ClerkPrincipal principal) {
        return Member.builder()
                .clerkId(principal.getClerkId())
                .name(Member.truncateName(principal.getFullName()))
                .nickname(dto.nickname())
                .image(dto.imageUrl())
                .body(dto.body())
                .mainType(dto.mainType())
                .disclosure(true)
                .proposalAlarm(true)
                .used(MemberStatus.ACTIVE)
                .build();
    }

    public static MemberAgreement toMemberAgreement(Member member, Terms terms, boolean agreed) {
        return MemberAgreement.builder()
                .member(member)
                .terms(terms)
                .agreed(agreed)
                .build();
    }

    public static List<MemberAgreement> toMemberAgreements(
            Member member,
            List<Terms> termsList,
            List<MemberReqDTO.AgreementDTO> agreementDTOs
    ) {
        return agreementDTOs.stream()
                .map(dto -> {
                    Terms terms = termsList.stream()
                            .filter(t -> t.getId().equals(dto.termsId()))
                            .findFirst()
                            .orElseThrow(() -> new MemberException(MemberErrorReason.TERMS_NOT_FOUND));
                    return toMemberAgreement(member, terms, Boolean.TRUE.equals(dto.agreed()));
                })
                .collect(Collectors.toList());
    }

    public static MemberCategory toMemberCategory(Member member, Category category) {
        return MemberCategory.builder()
                .member(member)
                .category(category)
                .build();
    }

    public static List<MemberCategory> toMemberCategories(Member member, List<Category> categories) {
        return categories.stream()
                .map(category -> toMemberCategory(member, category))
                .collect(Collectors.toList());
    }

    public static DevTechstack toDevTechstack(Member member, Techstack techstack) {
        return DevTechstack.builder()
                .member(member)
                .techstack(techstack)
                .source(TechstackSource.MANUAL)
                .build();
    }

    public static List<DevTechstack> toDevTechstacks(Member member, List<Techstack> techstacks) {
        return techstacks.stream()
                .map(techstack -> toDevTechstack(member, techstack))
                .collect(Collectors.toList());
    }

    public static Contact toSignupContact(Member member, ContactType type, String value) {
        return Contact.builder()
                .member(member)
                .contactType(type)
                .value(value)
                .build();
    }

    public static MemberResDTO.SignupResultDTO toSignupResultDTO(Member member) {
        return MemberResDTO.SignupResultDTO.builder()
                .nickname(member.getNickname())
                .mainType(member.getMainType())
                .build();
    }

    public static MemberResDTO.TermsDTO toTermsDTO(Terms terms) {
        return MemberResDTO.TermsDTO.builder()
                .termsId(terms.getId())
                .title(terms.getTitle())
                .content(terms.getContent())
                .required(terms.getRequired())
                .build();
    }

    public static MemberResDTO.TermsListDTO toTermsListDTO(List<Terms> termsList) {
        List<MemberResDTO.TermsDTO> termsDTOs = termsList.stream()
                .map(MemberConverter::toTermsDTO)
                .collect(Collectors.toList());

        return MemberResDTO.TermsListDTO.builder()
                .terms(termsDTOs)
                .build();
    }

    public static Contact toContact(Member member, MemberReqDTO.ContactDTO dto) {
        return Contact.builder()
                .member(member)
                .contactType(dto.type())
                .value(dto.value())
                .link(dto.link())
                .build();
    }

    public static List<Contact> toContacts(Member member, MemberReqDTO.ContactDTO[] dtos) {
        return Arrays.stream(dtos)
                .map(dto -> toContact(member, dto))
                .collect(Collectors.toList());
    }

    public static MemberResDTO.MemberProfileDTO toOwnerProfileDTO(
            Member member,
            List<MemberCategory> memberCategories,
            List<Contact> contacts
    ) {
        return toMemberProfileDTO(toOwnerDetailDTO(member), memberCategories, contacts, member.getClerkId());
    }

    public static MemberResDTO.MemberProfileDTO toOtherProfileDTO(
            Member member,
            List<MemberCategory> memberCategories,
            List<Contact> contacts
    ) {
        return toMemberProfileDTO(toOtherDetailDTO(member), memberCategories, contacts, member.getClerkId());
    }

    private static MemberResDTO.MemberProfileDTO toMemberProfileDTO(
            MemberResDTO.MemberDetailDTO memberDTO,
            List<MemberCategory> memberCategories,
            List<Contact> contacts,
            String clerkId
    ) {

        List<CategoryGenre> domains = memberCategories.stream()
                .map(mc -> mc.getCategory().getGenre())
                .collect(Collectors.toList());

        List<MemberResDTO.ContactDTO> contactDTOs = contacts.stream()
                .map(contact -> MemberResDTO.ContactDTO.builder()
                        .type(contact.getContactType())
                        .value(contact.getValue())
                        .link(contact.getLink())
                        .build())
                .collect(Collectors.toList());

        return MemberResDTO.MemberProfileDTO.builder()
                .member(memberDTO)
                .domains(domains)
                .contacts(contactDTOs)
                .clerkId(clerkId)
                .build();
    }

    public static MemberResDTO.MemberListItemDTO toMemberListItemDTO(
            Member member,
            List<MemberCategory> memberCategories,
            List<DevTechstack> devTechstacks
    ) {
        MemberResDTO.MemberDetailDTO memberDTO = toOtherDetailDTO(member);

        List<CategoryGenre> domains = memberCategories.stream()
                .map(mc -> mc.getCategory().getGenre())
                .collect(Collectors.toList());

        List<MemberResDTO.TechstackItemDTO> techstacks = devTechstacks.stream()
                .map(dt -> MemberResDTO.TechstackItemDTO.builder()
                        .techstackId(dt.getTechstack().getId())
                        .name(dt.getTechstack().getName().toString())
                        .genre(dt.getTechstack().getGenre())
                        .source(dt.getSource())
                        .build())
                .collect(Collectors.toList());

        return MemberResDTO.MemberListItemDTO.builder()
                .member(memberDTO)
                .domains(domains)
                .techstacks(techstacks)
                .positions(toPositions(devTechstacks))
                .build();
    }

    /**
     * 보유 기술스택의 최상위 스택 중 포지션(BACKEND, FRONTEND, INFRA)만 모아 반환한다.
     * 추천 쿼리의 포지션 조건과 같은 기준이라 REACT만 가진 개발자도 FRONTEND로 잡힌다.
     * 순서는 TechName 선언 순서, 중복은 제거한다.
     */
    public static List<TechName> toPositions(List<DevTechstack> devTechstacks) {
        return devTechstacks.stream()
                .map(dt -> toRootTechstack(dt.getTechstack()).getName())
                .filter(POSITIONS::contains)
                .distinct()
                .sorted()
                .toList();
    }

    private static Techstack toRootTechstack(Techstack techstack) {
        Techstack root = techstack;
        while (root.getParentStack() != null) {
            root = root.getParentStack();
        }
        return root;
    }

    public static MemberResDTO.MemberDetailDTO toOwnerDetailDTO(Member member) {
        return toBaseDetailDTO(member)
                .proposalAlarm(member.getProposalAlarm())
                .build();
    }

    public static MemberResDTO.MemberDetailDTO toOtherDetailDTO(Member member) {
        return toBaseDetailDTO(member)
                .build();
    }

    private static MemberResDTO.MemberDetailDTO.MemberDetailDTOBuilder toBaseDetailDTO(Member member) {
        return MemberResDTO.MemberDetailDTO.builder()
                .nickname(member.getNickname())
                .address(member.getAddress())
                .disclosure(member.getDisclosure())
                .mainType(member.getMainType())
                .imageUrl(member.getImage())
                .body(member.getBody())
                .used(member.getUsed())
                .createdAt(member.getCreatedAt());
    }

    public static MemberResDTO.DeveloperDTO toDeveloperDTO(Member member, List<DevTechstack> devTechstacks) {
        List<String> techstackNames = devTechstacks.stream()
                .map(dt -> dt.getTechstack().getName().toString())
                .collect(Collectors.toList());

        return MemberResDTO.DeveloperDTO.builder()
                .nickname(member.getNickname())
                .image(member.getImage())
                .body(member.getBody())
                .techstacks(techstackNames)
                .build();
    }

    public static MemberResDTO.RecommendedDeveloperDTO toRecommendedDeveloperDTO(
            Member member,
            List<MemberCategory> memberCategories,
            List<DevTechstack> devTechstacks,
            Double totalScore,
            Double similarityScorePercent,
            Double techstackScorePercent,
            Boolean domainMatch,
            List<String> matchedTechstacks
    ) {
        MemberResDTO.MemberDetailDTO memberDTO = toOtherDetailDTO(member);

        List<CategoryGenre> domains = memberCategories.stream()
                .map(mc -> mc.getCategory().getGenre())
                .collect(Collectors.toList());

        List<MemberResDTO.TechstackItemDTO> techstacks = devTechstacks.stream()
                .map(dt -> MemberResDTO.TechstackItemDTO.builder()
                        .techstackId(dt.getTechstack().getId())
                        .name(dt.getTechstack().getName().toString())
                        .genre(dt.getTechstack().getGenre())
                        .source(dt.getSource())
                        .build())
                .collect(Collectors.toList());

        return MemberResDTO.RecommendedDeveloperDTO.builder()
                .member(memberDTO)
                .domains(domains)
                .techstacks(techstacks)
                .positions(toPositions(devTechstacks))
                .totalScore(totalScore)
                .similarityScorePercent(similarityScorePercent)
                .techstackScorePercent(techstackScorePercent)
                .domainMatch(domainMatch)
                .matchedTechstacks(matchedTechstacks)
                .build();
    }

    public static MemberResDTO.GithubLinkStatusDTO toGithubLinkStatusDTO(boolean githubLinked, String githubUsername) {
        return MemberResDTO.GithubLinkStatusDTO.builder()
                .githubLinked(githubLinked)
                .githubUsername(githubUsername)
                .build();
    }

    public static MemberResDTO.GitRepoDTO toGitRepoDTO(GitRepoUrl gitRepoUrl, boolean hasReport) {
        return MemberResDTO.GitRepoDTO.builder()
                .gitRepoId(gitRepoUrl.getId())
                .name(GitUrlParser.extractRepoName(gitRepoUrl.getGitUrl()))
                .gitUrl(gitRepoUrl.getGitUrl())
                .description(gitRepoUrl.getGitDescription())
                .hasReport(hasReport)
                .build();
    }

    public static MemberResDTO.GitRepoListDTO toGitRepoListDTO(List<GitRepoUrl> gitRepoUrls, List<Long> repoIdsWithReport) {
        List<MemberResDTO.GitRepoDTO> repos = gitRepoUrls.stream()
                .map(repo -> toGitRepoDTO(repo, repoIdsWithReport.contains(repo.getId())))
                .collect(Collectors.toList());

        return MemberResDTO.GitRepoListDTO.builder()
                .repos(repos)
                .build();
    }
}
