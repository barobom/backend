package com.barobom.backend.admin.hospital;

import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.hospital.*;
import com.barobom.backend.hospital.registration.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 관리자에게 신청을 보여주고 병원 생성·일정 복사·소속 연결·심사를 한 번에 처리한다. */
@Service
public class HospitalApprovalService {
    private final HospitalSignupApplicationRepository applications;
    private final HospitalApplicationHoursRepository applicationHours;
    private final HospitalRepository hospitals;
    private final HospitalOperatingHoursRepository operatingHours;
    private final UserAccountRepository accounts;

    /** 신청·계정·병원·운영 일정 저장소를 연결한다. */
    public HospitalApprovalService(HospitalSignupApplicationRepository applications,
            HospitalApplicationHoursRepository applicationHours, HospitalRepository hospitals,
            HospitalOperatingHoursRepository operatingHours, UserAccountRepository accounts) {
        this.applications = applications; this.applicationHours = applicationHours; this.hospitals = hospitals;
        this.operatingHours = operatingHours; this.accounts = accounts;
    }

    /** 현재 페이지와 관계없는 상태별 전체 건수를 같은 조회 시점 기준으로 반환한다. */
    @Transactional(readOnly = true)
    public HospitalApprovalDtos.Summary summary(AuthDtos.Account caller) {
        requireAdmin(caller);
        return new HospitalApprovalDtos.Summary(applications.countByStatus(HospitalApplicationStatus.PENDING),
                applications.countByStatus(HospitalApplicationStatus.APPROVED), applications.countByStatus(HospitalApplicationStatus.REJECTED));
    }

    /** 상태별 신청을 최신순으로 조회하고 담당자 이름은 한 번에 읽어 목록에 붙인다. */
    @Transactional(readOnly = true)
    public HospitalApprovalDtos.ApplicationPage list(AuthDtos.Account caller, HospitalApplicationStatus status, int page, int size) {
        // 1. 관리자 권한과 페이지 범위를 확인해 과도한 목록 조회를 막는다.
        requireAdmin(caller);
        if (page < 0 || size < 1 || size > 50) throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "page는 0 이상, size는 1~50이어야 합니다.");
        // 2. 같은 접수 시각도 순서가 일정하도록 ID를 보조 정렬하고 담당자는 일괄 조회한다.
        var result = applications.findByStatus(status, PageRequest.of(page, size, Sort.by(
                Sort.Order.desc("createdAt"), Sort.Order.desc("id"))));
        var applicants = accounts.findAllById(result.getContent().stream().map(HospitalSignupApplication::getApplicantAccountId).toList())
                .stream().collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        // 3. 목록에는 담당자 이름까지만 포함하고 이메일·연락처는 반환하지 않는다.
        var items = result.getContent().stream().map(application -> new HospitalApprovalDtos.Item(application.getId(),
                application.getInformation().getName(), application.getInformation().getDepartmentCode(),
                applicant(applicants.get(application.getApplicantAccountId())).getName(), application.getCreatedAt(), application.getStatus())).toList();
        return new HospitalApprovalDtos.ApplicationPage(items, page, size, result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    /** 상세 패널에 신청 당시 병원·일정과 마스킹한 담당자 연락처를 반환한다. */
    @Transactional(readOnly = true)
    public HospitalApprovalDtos.Detail detail(AuthDtos.Account caller, UUID id) {
        // 1. 관리자만 지정한 신청의 상세 정보를 조회한다.
        requireAdmin(caller);
        var application = applications.findById(id).orElseThrow(this::notFound);
        var account = applicant(accounts.findById(application.getApplicantAccountId()).orElse(null));
        // 2. 공개할 연락처를 마스킹하고 비밀번호·동의 기록을 제외한 응답을 만든다.
        var contact = new HospitalApprovalDtos.Applicant(account.getId(), account.getName(), account.getEmail(), maskedPhone(account.getPhoneNumber()));
        return new HospitalApprovalDtos.Detail(application.getId(), application.getStatus(), contact,
                HospitalRegistrationDtos.HospitalInput.from(application.getInformation()),
                applicationHours.findByIdOwnerIdOrderByIdDayOfWeekAsc(id).stream().map(HospitalRegistrationDtos.DayHours::from).toList(),
                application.getCreatedAt(), application.getReviewedAt(), application.getReviewedBy(),
                application.getRejectionReason(), application.getApprovedHospitalId());
    }

    /** 같은 신청의 중복 심사를 막고 병원·일정·계정 소속·승인 결과를 모두 저장한다. */
    @Transactional
    public HospitalApprovalDtos.ReviewResult approve(AuthDtos.Account caller, UUID id) {
        // 1. 신청부터 잠그고 검토자·신청자·일정의 현재 상태를 확인한다.
        var application = pending(caller, id);
        var reviewer = reviewer(caller);
        var account = applicant(accounts.findForUpdate(application.getApplicantAccountId()).orElse(null));
        if (account.getRole() != Role.HOSPITAL_ADMIN || account.getHospitalId() != null) throw applicantConflict();
        var hours = applicationHours.findForReview(id);
        if (hours.size() != 7) throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_SCHEDULE_INCOMPLETE", "월~일 운영 일정이 모두 있어야 승인할 수 있습니다.");
        // 2. 사업자 중복은 DB UNIQUE 제약까지 확인하고 신청 값을 복사해 실제 병원·일정을 만든다.
        Hospital hospital = registerHospital(application.getInformation());
        operatingHours.saveAllAndFlush(hours.stream().map(day -> HospitalOperatingHours.of(hospital.getId(),
                day.getId().getDayOfWeek(), day.getHours().copy())).toList());
        // 3. 승인 전에 소속이 없던 담당자 계정을 실제 병원과 연결한다.
        account.assignHospital(hospital.getId());
        accounts.saveAndFlush(account);
        // 4. 클라이언트 입력 대신 서버 검토자·시각으로 승인한다. 마지막 저장 실패도 전부 롤백한다.
        application.approve(reviewer.getId(), hospital.getId(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        applications.saveAndFlush(application);
        return HospitalApprovalDtos.ReviewResult.from(application);
    }

    /** 승인 대기 신청을 반려하며 실제 병원이나 계정 소속은 만들지 않는다. */
    @Transactional
    public HospitalApprovalDtos.ReviewResult reject(AuthDtos.Account caller, UUID id, HospitalApprovalDtos.Rejection input) {
        // 1. 같은 신청을 다른 요청이 심사 중이면 기다린 뒤 최신 상태를 확인한다.
        var application = pending(caller, id);
        var reviewer = reviewer(caller);
        // 2. 서버에서 확인한 검토자·시각과 필수 사유를 기록한다.
        application.reject(reviewer.getId(), input.rejectionReason(), Instant.now().truncatedTo(ChronoUnit.MICROS));
        applications.saveAndFlush(application);
        return HospitalApprovalDtos.ReviewResult.from(application);
    }

    /** 반려된 신청을 다시 대기로 돌리고 기존 신청·계정·일정은 유지한다. */
    @Transactional
    public HospitalApprovalDtos.RejectionCancellationResult cancelRejection(AuthDtos.Account caller, UUID id) {
        // 1. 관리자 권한을 확인하고 같은 신청의 심사·취소 요청이 겹치지 않도록 잠근다.
        requireAdmin(caller);
        var application = applications.findForReview(id).orElseThrow(this::notFound);
        if (application.getStatus() != HospitalApplicationStatus.REJECTED) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_NOT_REJECTED", "반려된 신청만 취소할 수 있습니다. 현재 상태를 다시 조회해 주세요.");
        }
        // 2. 현재 DB에서도 관리자 역할을 확인한 뒤 반려 결과를 함께 초기화한다.
        reviewer(caller);
        application.cancelRejection();
        // 3. 저장에 실패하면 초기화도 롤백하고, 성공하면 신청 ID와 대기 상태만 반환한다.
        applications.saveAndFlush(application);
        return new HospitalApprovalDtos.RejectionCancellationResult(application.getId(), application.getStatus());
    }

    /** 신청 행을 잠가 승인·반려가 경쟁해도 먼저 처리된 한 요청만 성공하도록 한다. */
    private HospitalSignupApplication pending(AuthDtos.Account caller, UUID id) {
        requireAdmin(caller);
        var application = applications.findForReview(id).orElseThrow(this::notFound);
        if (application.getStatus() != HospitalApplicationStatus.PENDING) {
            throw new ApiException(HttpStatus.CONFLICT, "APPLICATION_ALREADY_REVIEWED", "이미 심사한 신청입니다. 현재 결과를 다시 조회해 주세요.");
        }
        return application;
    }

    /** 승인 중 역할 변경·삭제가 끼어들지 않도록 실제 관리자 계정을 잠그고 확인한다. */
    private UserAccount reviewer(AuthDtos.Account caller) {
        var account = accounts.findForReview(caller.id()).orElseThrow(this::accessDenied);
        if (account.getRole() != Role.SYSTEM_ADMIN) throw accessDenied();
        return account;
    }

    /** 다른 신청의 동시 승인도 사업자등록번호가 같으면 하나만 실제 병원을 만들게 한다. */
    private Hospital registerHospital(HospitalInformation information) {
        if (hospitals.existsByInformationBusinessRegistrationNumber(information.getBusinessRegistrationNumber())) throw alreadyRegistered();
        try {
            return hospitals.saveAndFlush(Hospital.register(information.copy()));
        } catch (DataIntegrityViolationException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && "23000".equals(sql.getSQLState()) && sql.getErrorCode() == 1062) throw alreadyRegistered();
            }
            throw failure;
        }
    }

    /** 내부 서비스 호출에서도 관리자 역할을 확인한다. */
    private void requireAdmin(AuthDtos.Account caller) { if (caller.role() != Role.SYSTEM_ADMIN) throw accessDenied(); }

    /** 없는 신청자 상태를 조용히 보완하지 않고 심사 충돌로 안내한다. */
    private UserAccount applicant(UserAccount account) { if (account == null) throw applicantConflict(); return account; }

    /** 저장된 휴대전화만 마스킹하며 미입력·지원 형식 외 값은 노출하지 않는다. */
    private String maskedPhone(String phone) { return com.barobom.backend.common.ContactMasking.phone(phone); }

    /** 신청을 찾지 못했을 때 사용할 공개 오류다. */
    private ApiException notFound() { return new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND", "가입 신청을 찾을 수 없습니다."); }
    /** 관리자 권한이 없거나 심사 중 사라진 경우 사용할 공개 오류다. */
    private ApiException accessDenied() { return new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "관리자만 심사할 수 있습니다."); }
    /** 승인할 신청자 계정 상태가 달라진 경우 사용할 공개 오류다. */
    private ApiException applicantConflict() { return new ApiException(HttpStatus.CONFLICT, "APPLICANT_STATE_CONFLICT", "신청자 계정의 역할과 병원 소속을 확인해 주세요."); }
    /** 이미 등록된 사업자와 충돌한 경우 사용할 공개 오류다. */
    private ApiException alreadyRegistered() { return new ApiException(HttpStatus.CONFLICT, "HOSPITAL_ALREADY_REGISTERED", "같은 사업자등록번호의 병원이 이미 등록되어 있습니다."); }
}
