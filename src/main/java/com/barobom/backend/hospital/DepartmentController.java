package com.barobom.backend.hospital;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.Arrays;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 로그인 전 병원 가입 화면에서 사용하는 공개 진료과 목록을 제공한다. */
@RestController
@RequestMapping("/api/v1/departments")
public class DepartmentController {
    /** 가입에서 허용하는 진료과를 enum 선언 순서대로 반환하며 DB를 조회하지 않는다. */
    @GetMapping
    @Operation(summary = "진료과 목록 조회", description = "로그인 없이 병원 가입에 사용할 진료과 10개의 code와 한글 name을 조회합니다. "
            + "응답은 배열이며 name을 화면에 표시하고 code를 hospital.departmentCode로 제출합니다. 가입 검증과 같은 enum을 사용합니다. 요청 본문과 페이지 조건은 없습니다.")
    @ApiResponse(responseCode = "200", description = "가입 가능한 진료과 목록(code·name)")
    public List<DepartmentDtos.Option> listDepartments() {
        return Arrays.stream(DepartmentCode.values()).map(DepartmentDtos.Option::from).toList();
    }
}
