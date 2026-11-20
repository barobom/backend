package com.barobom.backend.hospital.search;

import com.barobom.backend.common.ApiError;
import com.barobom.backend.hospital.DepartmentCode;
import com.barobom.backend.security.AccountAuthenticationToken;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.responses.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.util.UUID;
import org.springframework.web.bind.annotation.*;

/** 환자 화면의 지도 범위 병원 탐색과 병원 상세 API다. /api/v1/hospitals/**는 환자만 사용한다. */
@RestController
@RequestMapping("/api/v1/hospitals")
@SecurityRequirement(name = "bearerAuth")
@ApiResponses({
    @ApiResponse(responseCode = "401", description = "UNAUTHORIZED", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "403", description = "ACCESS_DENIED·ACCOUNT_SUSPENDED: ACTIVE 환자만 가능", content = @Content(schema = @Schema(implementation = ApiError.class))),
    @ApiResponse(responseCode = "503", description = "AUTHENTICATION_UNAVAILABLE: 현재 계정 상태 조회 장애", content = @Content(schema = @Schema(implementation = ApiError.class)))
})
public class HospitalSearchController {
    private final HospitalSearchService search;

    /** 병원 탐색·상세 기능을 연결한다. */
    public HospitalSearchController(HospitalSearchService search) { this.search = search; }

    /** 지도 범위 안의 이용 중인 병원을 한 페이지 반환한다. */
    @GetMapping
    @Operation(summary = "지도 범위 병원 탐색", description = "south·north·west·east(WGS84)로 지정한 지도 범위 안에서 이용 중이고 좌표가 있는 병원을 반환합니다. "
            + "south ≤ north, west ≤ east여야 합니다. departmentCode는 GET /api/v1/departments의 code, keyword는 병원명 부분 검색(최대 100자)입니다. "
            + "centerLat·centerLng(함께 보내야 함)가 있으면 가까운 순으로 정렬하고 distanceMeters·walkMinutes(67m/분, 올림)를 채웁니다. 없으면 이름순이고 두 값은 null입니다. "
            + "limit은 기본 20·최대 100이며, hasNext=true면 nextCursor를 cursor로 보내 다음 페이지를 읽습니다. "
            + "isOpenNow·earliestAvailableAt은 Asia/Seoul 현재 시각과 운영 일정·임시 휴무·예약으로 계산합니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "병원 목록과 다음 페이지 정보"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: 범위 누락·역전·값 범위, 잘못된 진료과·cursor·limit, 기준 위치 한쪽만 전송", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalSearchDtos.Page search(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @Parameter(example = "37.470") @RequestParam Double south, @Parameter(example = "37.485") @RequestParam Double north,
            @Parameter(example = "126.970") @RequestParam Double west, @Parameter(example = "126.995") @RequestParam Double east,
            @RequestParam(required = false) DepartmentCode departmentCode,
            @RequestParam(required = false) String keyword,
            @Parameter(example = "37.4765") @RequestParam(required = false) Double centerLat,
            @Parameter(example = "126.9816") @RequestParam(required = false) Double centerLng,
            @Parameter(description = "이전 응답의 pageInfo.nextCursor") @RequestParam(required = false) String cursor,
            @Parameter(example = "20") @RequestParam(required = false) Integer limit) {
        return search.search(authentication.getAccount(), new HospitalSearchService.SearchInput(south, north, west, east, departmentCode,
                keyword, centerLat, centerLng, cursor, limit));
    }

    /** 이용 중인 병원의 상세와 요일별 운영 일정을 반환한다. */
    @GetMapping("/{hospitalId}")
    @Operation(summary = "병원 상세", description = "주소·전화·좌표, 요일별 운영 일정 7개(weekly), isOpenNow, 오늘부터 14일 안의 earliestAvailableAt을 반환합니다. "
            + "centerLat·centerLng를 함께 보내면 distanceMeters·walkMinutes를 채웁니다. 좌표 등록 전 병원은 latitude·longitude가 null입니다.")
    @ApiResponses({
        @ApiResponse(responseCode = "200", description = "병원 상세"),
        @ApiResponse(responseCode = "400", description = "INVALID_REQUEST: ID 형식, 기준 위치 값 범위·한쪽만 전송", content = @Content(schema = @Schema(implementation = ApiError.class))),
        @ApiResponse(responseCode = "404", description = "HOSPITAL_NOT_FOUND: 없거나 이용 정지된 병원", content = @Content(schema = @Schema(implementation = ApiError.class)))
    })
    public HospitalSearchDtos.Detail detail(@Parameter(hidden = true) AccountAuthenticationToken authentication,
            @PathVariable UUID hospitalId,
            @Parameter(example = "37.4765") @RequestParam(required = false) Double centerLat,
            @Parameter(example = "126.9816") @RequestParam(required = false) Double centerLng) {
        return search.detail(authentication.getAccount(), hospitalId, centerLat, centerLng);
    }
}
