# 싸다구 (SSADAGU)

<!-- TODO: 로고 또는 대표 이미지 (docs/assets/images/) -->

## 🛒 프로젝트 소개

> "검은 맥북 프로 100만원 이하 미개봉" — 말하듯이 검색하는, **신뢰 기반 중고거래 플랫폼**

분명히 올라와 있는 물건인데 검색하면 안 나온 적 있지 않으신가요?
판매자는 **"MacBook Pro 미드나이트"** 라고 올리고, 구매자는 **"검정 맥북"** 이라고 검색합니다. 싸다구는 LLM이 검색 문장에서 브랜드·제품명·색상·가격·상태를 뽑아 조건으로 바꿔 찾습니다.

이 사람을 믿고 거래해도 될지 고민할 필요도 없습니다.
**동네 인증, 1원 송금 계좌 인증, 생체 인증**을 거친 사람만 채팅과 거래를 할 수 있고, 결제는 판매자가 요청한 금액 그대로만 승인됩니다.

🔗 **직접 써보기**: [https://ssadagu.changhee.dev](https://ssadagu.changhee.dev)

---

## 📅 프로젝트 기간

| 기간 | 내용 |
|---|---|
| 2026.02 ~ 2026.04 | 설계, 개발, 홈서버 배포와 CI/CD 구축 |
| 2026.05 ~ | 운영, AI 검색 실측과 버그 수정, 보안·결제 점검 |

자세한 흐름은 [개발 여정](./docs/DEVELOPMENT_HISTORY.md)에 있습니다.

---

## ✨ 주요 기능

### 1. AI 자연어 검색

> 핵심 기술: **LLM Text-to-Filter, JPA Specification, MySQL FULLTEXT(ngram)**

- **문장을 조건으로 바꾸는 검색**
    - LLM이 검색 문장에서 브랜드·제품명·색상·가격·상태를 뽑아 하나의 쿼리로 만듭니다.
    - 동의어를 넓혀 찾습니다. 예를 들어 "맥북"은 MacBook과 애플로, "검정"은 블랙과 미드나이트로 넓힙니다.

    ```
    "검은 맥북 프로 100만원 이하 미개봉"
     → { brand: "Apple", product: "MacBook Pro", colors: ["검정"], maxPrice: 1000000, condition: "새상품" }
     → 동의어 확장 → 단일 SQL 쿼리
    ```

- **검색이 멈추지 않게 하는 장치**
    - LLM 호출이 실패하면 키워드 검색으로 바꿔 찾습니다.
    - 조건 검색 결과가 0건이면 FULLTEXT(ngram) 관련도 검색으로 다시 찾습니다.
- **비용과 속도**
    - 같은 검색어의 LLM 필터는 1시간 동안 재사용합니다.
    - 상품 정보 추출은 비동기로 처리하고, 실패한 상품은 10분마다 다시 시도합니다.
- **안전한 쿼리**
    - LLM 응답은 JSON으로 받아 타입을 검증합니다.
    - 정해진 값 목록을 통과한 값만 쿼리에 들어가고, LLM 출력이 SQL에 그대로 들어가는 경로는 없습니다.

### 2. 단계별 신뢰 인증

> 핵심 기술: **JWT, Spring Security, 금융망 API(1원 송금), AES-GCM, HMAC**

```
가입(JWT) → 동네 인증(위치) → 계좌 인증(1원 송금 실명 확인) → 생체 인증(Face ID/지문)
UNVERIFIED ─────→ VERIFIED ──────→ ACTIVE
(채팅·거래 불가)   (제한적 이용)     (전체 기능)
```

- **인증 단계에 따른 권한:** 사용자 상태에 따라 채팅과 거래 범위가 열립니다.
- **계좌 보호**
    - 계좌번호는 AES-GCM으로 암호화해 저장합니다.
    - 같은 계좌의 중복 등록은 HMAC 해시로 막습니다.
    - 1원 인증은 5번 틀리면 다시 요청해야 합니다.

### 3. 실시간 채팅

> 핵심 기술: **WebSocket(STOMP), MySQL, 커서 기반 페이지네이션**

- **9종 메시지:** 텍스트, 이미지, 위치 공유, 결제 요청 등을 주고받는 1:1 채팅입니다.
- **권한 확인**
    - 연결할 때 JWT를 확인합니다.
    - 채팅방은 참여자만 구독할 수 있습니다.
    - 보낸 사람은 서버가 로그인 정보로 정합니다.
- **대화 기록:** 커서 기반 페이지네이션으로 이전 대화를 이어서 불러옵니다.

### 4. 안전 결제

> 핵심 기술: **TransactionTemplate, 비관적 잠금, 스케줄러 정산**

- **요청 내용 그대로 승인**
    - 판매자의 결제 요청(채팅방의 구매자, 합의한 금액, 24시간 만료)을 저장합니다.
    - 승인은 저장된 내용으로만 합니다.
- **이체 중 상태 기록**
    - 상품 잠금 밖에서 이체하고, 이체 전후 상태를 따로 저장합니다.
    - 금융망 응답이 늦어도 5분마다 도는 정산 작업이 거래를 마무리합니다.

### 5. 모바일 앱

> 핵심 기술: **Expo(React Native) WebView, 네이티브 브릿지**

- **하이브리드 구조:** 웹을 WebView로 띄우고, Face ID·지문·카메라 같은 네이티브 기능은 메시지 브릿지로 연결합니다.
- **브릿지 보호:** 브릿지는 싸다구 웹 페이지에서 온 요청에만 응답합니다.

---

## 📏 만들고 끝이 아니라, 측정하고 고쳤습니다

배포 후 운영 서버에 정답 세트를 넣고 검색 품질을 측정했습니다. 그 과정에서 **겉으로는 멀쩡해 보이지만 조용히 실패하던 버그 3건**을 찾아 고쳤습니다.

| 발견한 문제 | 원인 | 수정 후 |
|---|---|---|
| "미드나이트" 검색 시 매칭 실패 | 등록은 13색 목록으로 정규화하고, 검색은 원문 그대로 추출 | 실제 표현과 정규화 색상을 함께 저장 |
| 브랜드·제품명이 맞아도 결과 0건 | 존재하지 않는 카테고리 코드 기준으로 매칭 | 실제 코드 기준으로 매칭하고 목록 검증 |
| 상품 이미지가 안 보임 | 실제 저장소(MinIO)와 다른 가짜 AWS S3 URL 반환 | 실제 공개 경로 반환 |

| 측정 | 결과 |
|---|---|
| 표현만 바꾼 검색어 18건 | 기존 키워드 검색 0건 → 수정 후 **15건(83%)** |
| 정답 1건 + 함정 오답 5건 복합조건 테스트 | 정밀도·재현율 **100%** |
| LLM 사용량 한도 초과 상황 | 16건 중 14건 키워드 검색으로 안전하게 전환 |
| 0건 재검색(FULLTEXT) 추가 | 상품 정보 없음 23% → 58%, 있음 60% → 93% ([측정 도구](./tools/search-eval/)) |

→ [AI 검색 검증 리포트](./docs/AI_SEARCH_VALIDATION_REPORT.md)

---

## 🛠 기술 스택

| 영역 | 기술 |
|---|---|
| Backend | Java 21 · Spring Boot 4.0.9 · Spring Security · JPA(Hibernate) · WebSocket(STOMP) · JWT |
| Web | Next.js 16 · React 19 · TanStack Query · FSD 아키텍처 |
| Mobile | Expo 54 · React Native 0.81 · WebView |
| AI | LLM API (Groq / Claude 전환 가능) |
| Data | MySQL 8 (FULLTEXT ngram) · MinIO(S3 호환) |
| Infra | Docker Compose · Traefik · GitHub Actions(self-hosted) · Jenkins · 홈서버 |
| Monorepo | pnpm · Turborepo |

---

## 🏗 아키텍처

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/images/ssadagu-architecture-dark.png">
  <img src="./docs/assets/images/ssadagu-architecture-light.png" alt="싸다구 아키텍처">
</picture>

- 파란 선은 AI 검색 요청 흐름입니다. 웹 앱이 API 서버를 부르고, API 서버가 Groq로 검색 조건을 뽑은 뒤 MySQL에서 찾습니다.
- LLM은 설정(`ai.provider`)으로 Claude로 바꿀 수 있습니다.
- 채팅 브로커와 검색 필터 캐시는 서버 메모리에 있어서, 서버를 여러 대로 늘리면 공유 저장소로 옮겨야 합니다.
- 상자마다 코드 근거(파일·줄)를 확인해 그렸습니다. 원본은 [docs/assets/diagrams/architecture.json](./docs/assets/diagrams/architecture.json)입니다.

---

## 🗂 ERD

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./docs/assets/images/ssadagu-erd-dark.png">
  <img src="./docs/assets/images/ssadagu-erd-light.png" alt="싸다구 ERD">
</picture>

- 사용자 한 명은 계좌를 하나만 등록할 수 있습니다(`user_accounts.user_id` 유일).
- 채팅방은 상품과 구매자 쌍마다 하나입니다(`uk_product_buyer`).
- `payment_orders`는 결제 요청과 이체 진행 상태를, `transactions`는 끝난 거래를 저장합니다. 상품 하나에 완료 거래는 하나입니다.
- `chat_messages`는 외래 키 없이 방 번호와 보낸 사람 번호만 저장합니다.
- 엔티티 코드와 `schema.sql`을 기준으로 그렸습니다. 원본은 [docs/assets/diagrams/erd.mmd](./docs/assets/diagrams/erd.mmd)입니다.

---

## 🧭 주요 기술적 의사결정

| 결정 | 이유 |
|---|---|
| 채팅에 Redis 대신 MySQL | 중고거래 채팅은 거래를 위한 보조 수단이라 메시지 폭증 가능성이 낮고, 기록 보존이 더 중요합니다. 수평 확장 시 Redis Pub/Sub 전환 경로를 문서에 남겼습니다. |
| 0건 재검색에 Elasticsearch 대신 MySQL FULLTEXT | 이미 쓰는 MySQL에 내장돼 있어 서버를 늘리지 않습니다. 기존 결과가 0건일 때만 써서 잘 나오던 결과는 그대로 둡니다. |
| 결제 승인을 세 단계 트랜잭션으로 분리 | 외부 이체 동안 잠금을 잡지 않고, 중간에 멈춰도 어디까지 갔는지 DB에 남습니다. 메시지 큐는 서버 한 대 규모에 과하다고 판단했습니다. |
| 계좌 해시를 BCrypt에서 HMAC으로 | BCrypt는 같은 입력도 값이 달라 중복 계좌를 찾지 못합니다. 키 없는 SHA-256은 자릿수가 적은 계좌번호를 모두 대입해 볼 수 있습니다. |
| 앱을 WebView + 네이티브 브릿지로 | 남은 기간에 전 화면을 네이티브로 다시 만들 수 없어서 웹을 띄우고 필요한 기능만 브릿지로 연결했습니다. |

대안 비교와 근거는 [기술 설계 회고록](./docs/TECHNICAL_REPORT.md)과 [개선 설계 결정 기록](./docs/IMPROVEMENT_DECISIONS.md)에 있습니다.

---

## 📁 폴더 구조

<details open>
<summary><b>📦 Ssadagu (Root)</b></summary>

<pre>
├── 📁 Ssadagu-Backend/        Spring Boot API 서버
├── 📁 Ssadagu-Frontend/       pnpm + Turborepo 모노레포 (웹, 앱)
├── 📁 docs/                   설계·검증·트러블슈팅 문서
├── 📁 tools/search-eval/      검색 품질 측정 스크립트 (로컬 DB 전용)
├── 📁 .github/workflows/      홈서버 배포 (GitHub Actions, self-hosted)
└── 📄 Jenkinsfile
</pre>

<details>
<summary><b>☕ Ssadagu-Backend</b> — <code>com.twotwo.ssadagu</code></summary>

<pre>
├── domain/
│   ├── auth/            로그인, 토큰 재발급
│   ├── user/            가입, 사용자 상태(UNVERIFIED → VERIFIED → ACTIVE)
│   ├── account/         계좌 등록, 1원 송금 인증
│   ├── demanddeposit/   금융망 API 연동
│   ├── product/         상품, 찜, AI 메타데이터, AI 검색
│   │   └── service/     AIMetadataService · SearchFilterCache · ProductMetadataRetryScheduler
│   ├── chat/            채팅방, 메시지 (STOMP)
│   └── transaction/     결제 요청·승인·취소, 정산 스케줄러
└── global/
    ├── security/        JWT 필터, STOMP 인증(StompAuthInterceptor), 인증 단계 필터
    ├── config/          보안, WebSocket, S3, Swagger, RestTemplate 설정
    ├── error/           ErrorCode, 전역 예외 처리
    ├── service/         S3(MinIO) 업로드
    └── util/            AES-GCM·HMAC(AesUtil), 로그 마스킹
</pre>
</details>

<details>
<summary><b>⚛️ Ssadagu-Frontend</b></summary>

<pre>
├── apps/
│   ├── web/src/                 Next.js (Feature-Sliced Design)
│   │   ├── app/                 라우팅
│   │   ├── views/               페이지 (home, product-detail, chat-room, my ...)
│   │   ├── widgets/             header, product-list, chat-input, bottom-nav ...
│   │   ├── features/            auth, chat-messaging, create-product, transfer-payment, verify-account ...
│   │   ├── entities/            user, product, chat, transaction
│   │   └── shared/              API 클라이언트, 공통 유틸
│   └── native/                  Expo 앱 (WebView + 생체인증·카메라 브릿지)
└── packages/
    ├── shared/                  공통 코드용 패키지 (아직 거의 비어 있음)
    └── ui/                      공통 UI용 패키지 (아직 거의 비어 있음)
</pre>

의존 방향은 `app → views → widgets → features → entities → shared` 한 방향입니다. 채팅을 고칠 때는 `features/chat-messaging/`만 보면 됩니다.
</details>

</details>

---

## 👥 팀원 소개

<!-- TODO: 팀원 6명의 이름, 사진, 담당 역할을 채워 주세요 -->

| 이름 | 역할 |
|---|---|
|  |  |

---

## 📚 문서

| 문서 | 내용 |
|---|---|
| [시스템 아키텍처](./docs/ARCHITECTURE.md) | 전체 구성도, 핵심 요청 흐름, 배포 파이프라인, 한계와 확장 경로 |
| [기술 설계 회고록](./docs/TECHNICAL_REPORT.md) | 아키텍처 결정별 배경·대안 비교·회고 |
| [개선 설계 결정 기록](./docs/IMPROVEMENT_DECISIONS.md) | 권한·결제·검색·계좌 개선에서 비교한 대안과 선택 근거 |
| [AI 검색 검증 리포트](./docs/AI_SEARCH_VALIDATION_REPORT.md) | 실측 방법론, 정밀도/재현율, 발견한 버그 |
| [트러블슈팅 사례집](./docs/TROUBLESHOOTING.md) | 버그별 증상 → 추적 → 원인 → 수정 기록 |
| [개발 여정](./docs/DEVELOPMENT_HISTORY.md) | 커밋 로그로 재구성한 의사결정의 흐름 |
| [검색 측정 도구](./tools/search-eval/) | 정답 세트로 검색 재현율 측정 (로컬 DB 전용) |
| [작업 히스토리](./docs/history/) | 날짜별 작업·트러블슈팅 기록 |

---

## 📱 화면 구성

<!-- TODO: docs/assets/에 캡처나 GIF를 넣고 아래 표를 채워 주세요 -->

| AI 검색 | 상품 상세 | 채팅·결제 요청 | 계좌·생체 인증 |
| :---: | :---: | :---: | :---: |
|  |  |  |  |
