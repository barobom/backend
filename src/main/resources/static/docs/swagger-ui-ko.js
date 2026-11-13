/* Swagger 화면 문구만 한글화한다. 입력값·API 명세·요청·응답 데이터는 변경하지 않는다. */
(() => {
  "use strict";

  const labels = new Map(Object.entries({
    "Try it out": "직접 실행", "Execute": "요청 보내기", "Cancel": "취소",
    "Clear": "결과 지우기", "Reset": "초기화", "Authorize": "인증",
    "Available authorizations": "사용할 수 있는 인증 방식", "Authorized": "인증됨",
    "Apply credentials": "인증 적용", "Remove authorization": "인증 해제",
    "authorization button locked": "이 API의 인증 설정 (인증됨)",
    "authorization button unlocked": "이 API의 인증 설정 (미인증)",
    "Select a server": "서버 선택", "Logout": "인증 해제", "Close": "닫기", "Value:": "값:",
    "Parameters": "입력 항목", "No parameters": "입력 항목 없음", "Name": "이름",
    "Description": "설명", "required": "필수", "Request body": "요청 본문",
    "Responses": "응답", "Details": "상세 내용", "Code": "상태 코드", "Links": "연결", "No links": "연결 없음",
    "Media type": "응답 형식", "Media Type": "응답 형식",
    "Controls": "응답 형식은 ", "header.": " 헤더로 전달됩니다.", "Controls Accept header.": "응답을 받을 형식을 선택합니다.",
    "Parameter content type": "요청 본문 형식", "Response content type": "응답 본문 형식",
    "Send empty value": "빈 값 보내기", "Example Value": "값 예시", "Example": "예시", "Schema": "데이터 구조",
    "Schemas": "데이터 구조", "Request URL": "요청 주소", "Server response": "서버 응답",
    "Response body": "응답 본문", "Response headers": "응답 헤더", "Undocumented": "문서에 없는 응답",
    "Servers": "서버", "Select a definition": "API 문서 선택", "Download": "다운로드",
    "Expand operation": "API 펼치기", "Collapse operation": "API 접기",
    "Copy to clipboard": "클립보드에 복사", "Copy": "복사", "Copied!": "복사됨",
    "Please correct the following validation errors and try again.": "아래 입력 오류를 수정한 뒤 다시 요청해 주세요.",
    "Value must be a Guid": "UUID 형식의 값을 입력해 주세요.",
    "Value must be a number": "숫자를 입력해 주세요.", "Value must be an integer": "정수를 입력해 주세요.",
    "Value must be a string": "문자열을 입력해 주세요.", "Value must be a boolean": "true 또는 false를 입력해 주세요.",
    "Value must be a file": "파일을 선택해 주세요.", "Value must be a DateTime": "올바른 날짜·시간을 입력해 주세요.",
    "Required field is not provided": "필수 항목을 입력해 주세요.",
    "Required property not found": "필수 항목이 없습니다.",
    "Parameter string value must be valid JSON": "올바른 JSON 형식으로 입력해 주세요.",
    "No duplicates allowed": "중복 값을 입력할 수 없습니다."
  }));

  // 번역 대상은 Swagger의 화면 요소로 한정한다. 예시·명세·응답과 식별자는 제외한다.
  const scopes = ["button", "th", ".responses-table thead", "label", ".opblock-section-header", ".tab", ".validation-errors",
    ".validation-error", ".body-param__error", ".response-control-media-type",
    ".response-control-media-type__accept-message", ".response-col_links", ".dialog-ux", ".auth-container",
    ".topbar", ".servers-title", ".responses-inner > h4", ".responses-inner > h5",
    ".opblock-description-wrapper", ".parameter__name > span", ".models > h4"].join(",");
  const protectedContent = ["pre", "code", "textarea", "input", "option", "script", "style", ".renderedMarkdown",
    ".markdown", ".model", ".model-title__text", ".prop-name", ".prop-type",
    ".opblock-summary-path", ".opblock-summary-description"].join(",");

  /** 숫자 제한 등 값이 달라지는 검증 안내도 한글 문장으로 바꾼다. */
  function translateMessage(text) {
    const trimmed = text.trim();
    const plain = trimmed.replace(/\.$/, "");
    if (labels.has(trimmed)) return labels.get(trimmed);
    if (labels.has(plain)) return labels.get(plain);
    const field = trimmed.match(/^For '(.+?)'(?: at path '(.+?)')?: (.+)$/s);
    if (field) return `항목 '${field[1]}'${field[2] ? ` (경로 '${field[2]}')` : ""}: ${translateMessage(field[3])}`;
    const patterns = [
      [/^Value must be at least (.+) characters?$/, value => `최소 ${value}자 이상 입력해 주세요.`],
      [/^Value must be no longer than (.+) characters?$/, value => `최대 ${value}자까지 입력할 수 있습니다.`],
      [/^Value must be less than or equal to (.+)$/, value => `입력 가능한 최댓값은 ${value}입니다.`],
      [/^Value must be greater than or equal to (.+)$/, value => `입력 가능한 최솟값은 ${value}입니다.`],
      [/^Array must contain at least (.+) items?$/, value => `항목을 최소 ${value}개 입력해 주세요.`],
      [/^Array must not contain more th[ae]n (.+) items?$/, value => `항목은 최대 ${value}개까지 입력할 수 있습니다.`],
      [/^Value must follow pattern (.+)$/, value => `입력 형식이 올바르지 않습니다. 필요한 패턴: ${value}`]
    ];
    for (const [pattern, format] of patterns) {
      const match = plain.match(pattern);
      if (match) return format(match[1]);
    }
    return text;
  }

  /** 화면 요소의 안내만 바꾸며 JSON·문서 설명·사용자가 입력한 값은 건드리지 않는다. */
  function translateScreen(root) {
    // 1. 허용한 화면 영역 안의 텍스트 노드만 처리하고 기존 DOM 구조를 유지한다.
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    const texts = [];
    while (walker.nextNode()) texts.push(walker.currentNode);
    for (const node of texts) {
      const parent = node.parentElement;
      if (!parent || parent.closest(protectedContent) || !parent.closest(scopes)) continue;
      const original = node.nodeValue;
      const translated = translateMessage(original);
      if (translated !== original) node.nodeValue = translated;
    }
    // 2. 버튼의 접근성 안내와 안내용 속성만 바꾸고 value·name 등 데이터 속성은 유지한다.
    for (const element of root.querySelectorAll("button, select")) {
      for (const attribute of ["title", "aria-label"]) {
        const original = element.getAttribute(attribute);
        if (original) {
          const translated = translateMessage(original);
          if (translated !== original) element.setAttribute(attribute, translated);
        }
      }
    }
  }

  /** 실행 화면·인증 창·검증 오류처럼 늦게 렌더링되는 영역도 한글로 표시한다. */
  function initialize() {
    const root = document.getElementById("swagger-ui");
    if (!root) return;
    // 1. CSS로 생성되는 필수 표시도 한글로 바꾼다.
    const style = document.createElement("style");
    style.textContent = '.swagger-ui .parameter__name.required::after { content: "필수"; }';
    document.head.append(style);
    // 2. 여러 화면 변경을 한 프레임에 모아 처리하고 번역된 문구는 다시 바꾸지 않는다.
    let scheduled = false;
    const observer = new MutationObserver(() => {
      if (scheduled) return;
      scheduled = true;
      requestAnimationFrame(() => { scheduled = false; translateScreen(root); });
    });
    observer.observe(root, { childList: true, subtree: true, characterData: true,
      attributes: true, attributeFilter: ["title", "aria-label"] });
    translateScreen(root);
  }

  if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", initialize, { once: true });
  else initialize();
})();
