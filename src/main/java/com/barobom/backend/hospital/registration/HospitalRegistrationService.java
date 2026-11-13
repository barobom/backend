package com.barobom.backend.hospital.registration;

import static com.barobom.backend.auth.AccountInputRules.*;

import com.barobom.backend.auth.*;
import com.barobom.backend.common.ApiException;
import com.barobom.backend.hospital.*;
import java.time.Instant;
import java.time.LocalTime;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 병원 담당자 계정·신청서·일정을 함께 저장하고 로그인한 본인의 신청만 조회한다. */
@Service
public class HospitalRegistrationService {
    // 개발용 최초 버전이다. 프론트의 병원 정보 확인·활용 안내와 함께 변경한다.
    private static final String HOSPITAL_INFO_VERSION = "v1";
    private final UserAccountRepository accounts;
    private final HospitalSignupApplicationRepository applications;
    private final HospitalApplicationHoursRepository schedules;
    private final HospitalRepository hospitals;
    private final PasswordEncoder passwords;
    private final SignupPolicyService signupPolicy;

    /** 계정·신청·일정 저장소와 공통 비밀번호·동의 검증 기능을 연결한다. */
    public HospitalRegistrationService(UserAccountRepository accounts, HospitalSignupApplicationRepository applications,
            HospitalApplicationHoursRepository schedules, HospitalRepository hospitals,
            PasswordEncoder passwords, SignupPolicyService signupPolicy) {
        this.accounts = accounts; this.applications = applications; this.schedules = schedules;
        this.hospitals = hospitals; this.passwords = passwords; this.signupPolicy = signupPolicy;
    }

    /** 병원 가입에 필요한 현재 이용약관·개인정보·병원 정보 동의 버전을 반환한다. */
    public HospitalRegistrationDtos.Policy policy() {
        AuthDtos.SignupPolicy accountPolicy = signupPolicy.current();
        return new HospitalRegistrationDtos.Policy(accountPolicy.termsVersion(), accountPolicy.privacyVersion(), HOSPITAL_INFO_VERSION);
    }

    /** 세 저장 작업 중 하나라도 실패하면 계정·신청서·일정을 모두 되돌린다. */
    @Transactional
    public HospitalRegistrationDtos.Application submit(HospitalRegistrationDtos.Submit input) {
        // 1. 비밀번호·세 필수 동의·월~일 일정을 저장 전에 검증한다.
        AuthDtos.Signup accountInput = input.account();
        validatePassword(accountInput.password());
        signupPolicy.validate(accountInput.agreements());
        if (!HOSPITAL_INFO_VERSION.equals(input.hospitalInfoAgreement().version())) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "AGREEMENT_VERSION_MISMATCH", "현재 병원 정보 안내를 확인하고 다시 동의해 주세요.");
        }
        Map<Integer, OperatingHours> hours = validateHours(input.operatingHours());
        String businessNumber = input.hospital().businessRegistrationNumber().replace("-", "");
        if (hospitals.existsByInformationBusinessRegistrationNumber(businessNumber)) {
            throw new ApiException(HttpStatus.CONFLICT, "HOSPITAL_ALREADY_REGISTERED", "이미 등록된 병원입니다.");
        }

        // 2. 병원 역할로 담당자 계정을 만들고 실제 소속 병원은 비워 둔다.
        Instant agreedAt = Instant.now();
        AuthDtos.SignupPolicy policy = signupPolicy.current();
        UserAccount applicant;
        try {
            applicant = accounts.saveAndFlush(UserAccount.hospitalApplicant(normalizeEmail(accountInput.email()),
                    passwords.encode(accountInput.password()), accountInput.name(), accountInput.phoneNumber().replace("-", ""),
                    policy.termsVersion(), policy.privacyVersion(), agreedAt));
        } catch (DataIntegrityViolationException e) {
            // 계정 저장에서 확인된 MySQL 중복 오류만 이메일 충돌로 안내한다.
            for (Throwable cause = e; cause != null; cause = cause.getCause()) {
                if (cause instanceof java.sql.SQLException sql && "23000".equals(sql.getSQLState()) && sql.getErrorCode() == 1062) {
                    throw new ApiException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "이미 사용 중인 이메일입니다.");
                }
            }
            throw e;
        }

        // 3. 좌표 변환 없이 주소 문자열과 신청 당시의 동의·일정을 저장한다.
        var hospital = input.hospital();
        HospitalInformation information = new HospitalInformation(hospital.name(), hospital.departmentCode(), businessNumber,
                hospital.address(), hospital.addressDetail(), hospital.phoneNumber().replace("-", ""));
        HospitalSignupApplication application = applications.saveAndFlush(HospitalSignupApplication.submit(
                applicant.getId(), information, HOSPITAL_INFO_VERSION, agreedAt));
        List<HospitalApplicationHours> savedHours = schedules.saveAllAndFlush(hours.entrySet().stream()
                .map(entry -> HospitalApplicationHours.of(application.getId(), entry.getKey(), entry.getValue())).toList());

        // 4. 승인 대기 상태의 신청 정보만 반환하며 비밀번호·토큰·동의 기록은 제외한다.
        return response(application, new HospitalRegistrationDtos.Applicant(applicant.getId(), applicant.getEmail(),
                applicant.getName(), applicant.getPhoneNumber()), savedHours, null);
    }

    /** 승인 전에도 병원 계정이면 본인의 신청과 현재 반려 사유를 조회할 수 있다. */
    @Transactional(readOnly = true)
    public HospitalRegistrationDtos.Application own(AuthDtos.Account caller) {
        // 1. 승인 전에는 병원 관리 권한이 없으므로 현재 계정의 역할을 직접 확인한다.
        if (caller.role() != Role.HOSPITAL_ADMIN) {
            throw new ApiException(HttpStatus.FORBIDDEN, "ACCESS_DENIED", "병원 신청 계정만 조회할 수 있습니다.");
        }
        // 2. 요청에서 계정 ID를 받지 않고 인증된 본인의 계정으로만 신청서를 찾는다.
        HospitalSignupApplication application = applications.findByApplicantAccountId(caller.id()).orElseThrow(() ->
                new ApiException(HttpStatus.NOT_FOUND, "APPLICATION_NOT_FOUND", "가입 신청을 찾을 수 없습니다."));
        // 3. 인증 뒤 심사 결과가 바뀌었을 수도 있으므로 승인 상태와 병원 소속을 다시 대조한다.
        UUID hospitalId = application.getStatus() == HospitalApplicationStatus.APPROVED
                && Objects.equals(caller.hospitalId(), application.getApprovedHospitalId()) ? caller.hospitalId() : null;
        return response(application, new HospitalRegistrationDtos.Applicant(caller.id(), caller.email(), caller.name(), caller.phoneNumber()),
                schedules.findByIdOwnerIdOrderByIdDayOfWeekAsc(application.getId()), hospitalId);
    }

    /** 월~일이 한 번씩 있는지 확인하고 진료·점심·휴무 규칙에 맞는 일정을 만든다. */
    private Map<Integer, OperatingHours> validateHours(List<HospitalRegistrationDtos.DayHours> input) {
        Map<Integer, OperatingHours> result = new TreeMap<>();
        for (var day : input) {
            // 1. 같은 요일을 여러 번 제출하거나 휴무일에 시간을 보내는 것을 막는다.
            if (result.containsKey(day.dayOfWeek())) throw invalidHours();
            if (day.closed()) {
                if (day.openTime() != null || day.closeTime() != null || day.breakStart() != null || day.breakEnd() != null) throw invalidHours();
                result.put(day.dayOfWeek(), OperatingHours.closedDay());
                continue;
            }
            // 2. 진료일의 시작·종료와 점심시간 쌍을 확인한다.
            if (day.openTime() == null || day.closeTime() == null || (day.breakStart() == null) != (day.breakEnd() == null)) throw invalidHours();
            LocalTime open = LocalTime.parse(day.openTime()), close = LocalTime.parse(day.closeTime());
            LocalTime start = day.breakStart() == null ? null : LocalTime.parse(day.breakStart());
            LocalTime end = day.breakEnd() == null ? null : LocalTime.parse(day.breakEnd());
            // 3. 점심시간은 진료 시간 안에 있어야 하며 모든 시작 시각은 종료보다 빨라야 한다.
            if (!open.isBefore(close) || start != null && (start.isBefore(open) || !start.isBefore(end) || end.isAfter(close))) throw invalidHours();
            result.put(day.dayOfWeek(), OperatingHours.openDay(open, close, start, end));
        }
        if (result.size() != 7) throw invalidHours();
        return result;
    }

    /** 잘못된 운영 일정은 저장 오류 대신 공통 입력 오류로 안내한다. */
    private ApiException invalidHours() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "월~일의 진료·점심시간과 휴무 설정을 확인해 주세요.");
    }

    /** 엔티티에서 필요한 값만 꺼내고 일정은 월요일부터 정렬해 응답한다. */
    private HospitalRegistrationDtos.Application response(HospitalSignupApplication application,
            HospitalRegistrationDtos.Applicant applicant, List<HospitalApplicationHours> hours, UUID hospitalId) {
        return new HospitalRegistrationDtos.Application(application.getId(), application.getStatus(), applicant,
                HospitalRegistrationDtos.HospitalInput.from(application.getInformation()), hours.stream()
                        .sorted(Comparator.comparingInt(day -> day.getId().getDayOfWeek()))
                        .map(HospitalRegistrationDtos.DayHours::from).toList(),
                application.getCreatedAt(), application.getReviewedAt(), application.getRejectionReason(), hospitalId);
    }
}
