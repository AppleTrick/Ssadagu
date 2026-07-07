# 코드 리뷰 및 수정 계획 (2026-07-05)

> 문서 주장과 실제 코드를 대조한 리뷰 결과. 내부 작업용 문서 — 포트폴리오 README에는 링크하지 않음.
> 심각도순 정렬. 체크박스는 수정 완료 시 체크.

## 요약

| 심각도 | 건수 | 내용 |
|---|---|---|
| 🔴 High | 2 | sellerId 신뢰 문제(권한), 채팅 unread 동시성 + AI 잔재 주석 |
| 🟡 Medium | 4 | 업로드 파일 검증, AES 토큰 문서 표현, VerificationFilter 화이트리스트, 채팅방 생성 경합 처리 |
| 🟢 Low | 2 | extractJsonBlock 엣지케이스, AIMetadataService 테스트 부재 |

---

## 🔴 1. 상품 등록 시 클라이언트가 보낸 sellerId를 그대로 신뢰

- [ ] 수정

**위치**: `Ssadagu-Backend/.../product/controller/ProductController.java:34-38`, `ProductService.createProduct()`

**문제**: 컨트롤러가 `@AuthenticationPrincipal CustomUserDetails userDetails`를 파라미터로 받아놓고 **사용하지 않는다**. 서비스는 `request.getSellerId()`(클라이언트가 보낸 값)로 판매자를 조회한다. 유효한 토큰만 있으면 요청 바디의 sellerId를 조작해 **타인 명의로 상품을 등록**할 수 있다.

**수정 방법**:
1. `ProductService.createProduct(request, imageFiles)` 시그니처에 `Long currentUserId` 추가 (update/delete는 이미 이 패턴을 쓰고 있음 — 동일하게 맞추면 됨)
2. 컨트롤러에서 `userDetails.getUser().getId()`를 넘기고, 서비스에서 `request.getSellerId()` 대신 이 값 사용
3. DTO의 `sellerId` 필드 제거 (프론트 `create-product` feature에서 보내는 부분도 함께 제거)

**검증**: 다른 유저의 id를 sellerId로 넣은 등록 요청 → 본인 명의로 등록되는지(또는 400) 확인.

---

## 🔴 2. 채팅 unread count 동시성 유실 + AI 생성 잔재 코드

- [ ] 수정

**위치**: `Ssadagu-Backend/.../chat/service/ChatRoomService.java:75-116` (`updateLastMessage`, `resetUnreadCount`)

**문제 (2가지)**:
1. **동시성**: 읽고(조회) → 계산하고(+1) → 저장하는 read-modify-write 패턴. 동시에 메시지 2건이 오면 안 읽은 수 증가분이 유실될 수 있다 (lost update).
2. **코드 품질**: `// This is a simplified version, you might want to adjust unread counts logic` — AI 생성 영어 주석이 그대로 방치됨. 또한 JPA dirty checking을 두고 builder로 엔티티 전체를 재조립해 `save()`하는 어색한 패턴. 코드를 열어본 사람에게 "생성된 코드를 이해 없이 뒀다"는 인상을 주는 최악의 지점.

**수정 방법**:
1. 원자적 UPDATE 쿼리로 교체 — `ChatRoomRepository`에 `@Modifying` 쿼리 추가:
   ```java
   @Modifying
   @Query("UPDATE ChatRoom c SET c.lastMessage = :content, c.lastSentAt = :now, " +
          "c.unreadCountSeller = c.unreadCountSeller + (CASE WHEN :isBuyer = true THEN 1 ELSE 0 END), " +
          "c.unreadCountBuyer  = c.unreadCountBuyer  + (CASE WHEN :isBuyer = true THEN 0 ELSE 1 END) " +
          "WHERE c.id = :roomId")
   ```
   `resetUnreadCount`도 동일하게 UPDATE 쿼리화.
2. 영어 잔재 주석 삭제, builder 재조립 패턴 제거 (UPDATE 쿼리로 바꾸면 자연히 사라짐)
3. `ChatRoomDetailResponse`의 주석 처리된 `.imageUrl(...)` 줄(39행)도 정리 — 실제 첫 이미지 연결하거나 삭제

**검증**: 같은 방에 동시 메시지 N건 발송 스크립트 → unread가 정확히 N 증가하는지 확인. (이 검증 스크립트가 곧 "동시성 문제를 실측으로 확인했다"는 포트폴리오 스토리가 됨)

---

## 🟡 3. 업로드 파일 타입 검증 없음 (공개 버킷 + 임의 파일 = 피싱 벡터)

- [ ] 수정

**위치**: `Ssadagu-Backend/.../global/service/S3Service.java` (`uploadImage`, `getFileExtension`)

**문제**: 확장자·MIME 타입 검증이 전혀 없다. MinIO 버킷이 공개 읽기이므로 HTML/SVG 파일을 올리면 `s3.changhee.dev`에서 임의 페이지가 서빙된다 (피싱/stored XSS 벡터). 현재는 `.` 포함 여부만 확인.

**수정 방법**:
- 확장자 화이트리스트: `jpg, jpeg, png, gif, webp`
- `file.getContentType()`이 `image/*`인지 확인 (둘 다 체크 — 확장자만으로는 우회 가능)
- 파일 크기 상한도 이 기회에 명시 (`spring.servlet.multipart.max-file-size` 확인)

**검증**: `.html` 파일 업로드 시도 → 400 응답 확인.

---

## 🟡 4. "AES-256 암호화 localStorage" — 문서가 과대 포장 (코드가 아니라 문서 수정)

- [ ] 문서 수정

**위치**: 코드는 `Ssadagu-Frontend/apps/web/src/shared/auth/useAuthStore.ts` / 문서는 `docs/TECHNICAL_REPORT.md` 3장, README

**문제**: 복호화 `SECRET_KEY`가 프론트 번들에 함께 배포되므로, XSS 공격자도 같은 코드로 복호화할 수 있다. 실질 방어 효과는 난독화 수준. 그런데 회고록이 "(XSS 공격 시 직접 토큰 탈취 방지)"라고 설명하고 있어, 면접에서 "키는 어디 있죠?" 한 방에 무너지는 구조.

**수정 방법**: 코드 변경이 아니라 **문서의 표현 수정**이 핵심. TECHNICAL_REPORT 3장에 한계를 먼저 인정하는 문장 추가:
> "번들에 키가 포함되므로 완전한 XSS 방어는 아니며, 자동화 스크립트의 단순 localStorage 탈취를 어렵게 하는 수준이다. 근본 대책은 httpOnly + Secure 쿠키 기반 세션이며, WebView 환경에서의 쿠키 처리 이슈로 이번 범위에서는 채택하지 않았다."

여유가 되면 실제로 refreshToken만이라도 httpOnly 쿠키로 이전하는 것이 베스트.

---

## 🟡 5. VerificationFilter 화이트리스트 정리

- [ ] 수정

**위치**: `Ssadagu-Backend/.../global/security/VerificationFilter.java:27-37`

**문제**:
1. `/api/v1/users/**` — 너무 넓다. 주석엔 "프로필 정보 접근용"이라 했지만 users 하위 전체(동네 변경 등 상태 변경 API 포함)가 인증 상태 검증을 우회한다.
2. `/api/v1/chat/test/**` — 테스트 경로가 프로덕션 화이트리스트에 남아 있음. 해당 컨트롤러가 아직 존재하면 함께 삭제.

**수정 방법**: `/api/v1/users/**` → 실제 필요한 경로만 명시 (`/api/v1/users/me`, `/api/v1/users/signup` 등). chat/test 라인 삭제.

**검증**: UNVERIFIED 계정 토큰으로 동네 변경 API 호출 → 403 확인.

---

## 🟡 6. 채팅방 생성 경합 시 예외 처리 없음

- [ ] 수정

**위치**: `Ssadagu-Backend/.../chat/service/ChatRoomService.java:52-73` (`createOrGetChatRoom`)

**문제**: find → 없으면 create 패턴. 동시 요청 시 `uk_product_buyer` 유니크 제약이 중복 생성은 막아주지만, 진 쪽 요청은 `DataIntegrityViolationException`으로 500 에러를 받는다. "DB 제약으로 막았다"까지는 좋은데 마무리(우아한 복구)가 없다.

**수정 방법**: `DataIntegrityViolationException` catch 후 재조회해서 기존 방 반환:
```java
try {
    return chatRoomRepository.save(chatRoom);
} catch (DataIntegrityViolationException e) {
    return chatRoomRepository.findByProductIdAndBuyerId(productId, buyerId).orElseThrow();
}
```
(주의: 같은 트랜잭션 안에서 제약 위반 후 재조회하면 롤백 마킹될 수 있음 — `REQUIRES_NEW` 분리 또는 save를 별도 메서드로 빼는 것 검토)

---

## 🟢 7. extractJsonBlock 엣지케이스

- [ ] 수정

**위치**: `Ssadagu-Backend/.../product/service/AIMetadataService.java:487-499`

**문제**: LLM 응답에 여는 ``` 만 있고 닫는 게 없으면 `indexOf` 가 -1 → `substring` 예외. 상위 catch가 폴백 처리하므로 서비스 장애는 아니지만, 정상 처리 가능한 응답을 버리게 됨.

**수정 방법**: `end < 0`이면 문자열 끝까지 사용. 또는 첫 `{`부터 마지막 `}`까지 잘라내는 방식으로 단순화.

---

## 🟢 8. AIMetadataService 정규화 로직 테스트 추가

- [ ] 작성

**현황**: 테스트는 Product/Transaction 3개 클래스(644줄)뿐. 정작 가장 테스트 가치가 높은 `normalizeSearchFilter`, `toStringList`, `whitelistedOrNull`, `extractMetadataFields`, `parsePriceRange`(ProductService)는 커버가 없다. 전부 외부 의존 없는 순수 로직이라 테스트하기 제일 쉬운 부분.

**추천 테스트 케이스** (검증 리포트에서 실제로 발견한 버그를 그대로 케이스화):
- `"colors": "검정"` 문자열로 와도 리스트 변환되는지
- category가 "전자기기"(자유 텍스트)로 오면 null 처리되는지 (화이트리스트)
- sort에 `"DROP TABLE"` 같은 임의 값 → null 처리
- `"100만원 이하"` → maxPrice 1,000,000 / `"5.5만원 미만"` → 54,999
- 마크다운 코드블록 포함 응답에서 JSON 추출

이 테스트가 곧 "LLM 출력 방어를 테스트로 고정했다"는 포트폴리오 근거가 됨.

---

## 잘 만들어진 부분 (수정 불필요 — 면접 어필 재료)

- **가격 조건은 LLM이 아닌 정규식으로 선추출** (`ProductService.parsePriceRange`) — "숫자는 결정론적으로, 의미 해석만 LLM에게". 문서에 안 적혀 있으니 TECHNICAL_REPORT 4장에 추가할 것
- 화이트리스트 검증·관용 파싱·마크다운 제거 등 LLM 불신 설계가 코드 전반에 일관됨
- `afterCommit` + `@Async` 비동기 메타데이터 — 올바른 트랜잭션 경계 처리
- 찜/채팅 수 N+1 → 배치 조회, 구버전 데이터 metadata LIKE fallback

## 권장 작업 순서 (내일)

1. **#1 sellerId** (5분, 보안 효과 최대)
2. **#2 채팅 동시성 + 잔재 주석** (1~2시간, 인상 개선 효과 최대)
3. **#3 업로드 검증** (30분)
4. **#5 화이트리스트** (10분)
5. #4 문서 표현 수정 (10분)
6. #6, #7, #8은 여유 시
