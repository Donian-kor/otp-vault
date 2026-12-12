# Donian OTP Vault 개인정보 처리방침

시행일: **2026-12-12** · 적용 버전: **0.12.1 이상** (PC 확장프로그램 · 안드로이드 앱)

Donian(이하 "개발자")은 OTP Vault(PC 브라우저 확장프로그램 및 안드로이드 앱, 이하 "앱")의 이용자 개인정보를 중요하게 생각하며, 「개인정보 보호법」 및 Google Play 개발자 정책을 준수합니다. 이 개인정보 처리방침은 앱이 어떤 정보를 어떤 목적으로 처리하는지, 그리고 이용자의 권리를 어떻게 행사할 수 있는지를 안내합니다.

## 목차

1. 개인정보의 처리 목적
2. 처리하는 개인정보의 항목
3. 14세 미만 아동의 개인정보에 관한 사항
4. 개인정보의 처리 및 보유 기간
5. 개인정보의 파기 절차 및 방법
6. 개인정보의 제3자 제공에 관한 사항
7. 개인정보 처리업무의 위탁에 관한 사항
8. 개인정보의 국외 수집 및 이전에 관한 사항
9. 개인정보의 안전성 확보조치에 관한 사항
10. 민감정보의 공개 가능성 및 비공개를 선택하는 방법
11. 가명정보 처리에 관한 사항
12. 개인정보 자동 수집 장치의 설치·운영 및 거부에 관한 사항
13. 정보주체와 법정대리인의 권리·의무 및 행사방법에 관한 사항
14. 자동화된 결정에 관한 사항
15. 개인정보 보호책임자 및 문의처
16. 정보주체의 권익침해에 대한 구제방법
17. 개인정보 처리방침의 변경에 관한 사항

## 1. 개인정보의 처리 목적

개발자는 다음의 목적으로만 개인정보를 처리하며, 목적 외의 용도로 이용하지 않습니다. 이용 목적이 변경되는 경우에는 별도의 동의를 받는 등 필요한 조치를 이행할 예정입니다.

1. OTP 인증번호 생성 및 보관: 이용자가 등록한 OTP 계정 정보를 암호화해 저장하고, 일회용 인증번호를 만들어 보여 줍니다.
2. 계정 추가: QR 코드 스캔, `otpauth://` 주소 붙여넣기, 비밀키 직접 입력을 통한 계정 등록을 제공합니다.
3. 백업 및 복원: 이용자가 만든 암호화 백업 파일을 내보내고 가져올 수 있게 합니다.
4. 클라우드 동기화(선택 기능): 이용자가 켠 경우에 한해 암호화된 보관소 파일 하나를 이용자 본인의 구글 드라이브 앱 전용 폴더에 저장하여 여러 기기에서 같은 목록을 쓰게 합니다.

## 2. 처리하는 개인정보의 항목

앱은 개발자의 서버로 개인정보를 전송하지 않습니다. 아래 정보는 이용자의 기기 안에서만 처리되며, 클라우드 동기화를 켠 경우에만 암호화된 보관소 파일이 이용자 본인의 구글 드라이브로 전송됩니다.

| 정보 | 처리 목적 | 저장 방식 |
|---|---|---|
| OTP 계정 정보 (서비스 이름, 계정 이름, 비밀키, 방식·자릿수·주기·카운터, 즐겨찾기) | 인증번호 생성 및 표시 | 마스터 비밀번호로 암호화(Argon2id → AES-256-GCM)하여 PC는 확장프로그램 전용 저장소(`storage.local`)에, 안드로이드는 앱 전용 내부 저장 공간에 저장 |
| 설정값 (자동 잠금 시간, 정렬, 테마 등), 마지막 백업·동기화 시각, 클라우드 연결 여부 | 기능 설정 유지 | 암호화하지 않은 채 같은 저장소에 저장 (비밀 정보가 아님) |
| 마스터 비밀번호 | 보관소 잠금 해제 | **저장하지 않습니다.** 암호 키를 만드는 데만 사용합니다. |
| 암호 키 (PC "잠금 해제 유지" 또는 안드로이드 지문 잠금 해제 사용 시) | 비밀번호를 다시 묻지 않고 여는 기능 | PC는 브라우저 메모리(`storage.session`)에만 두며 잠금·기간 만료·브라우저 종료 시 삭제합니다. 안드로이드는 안드로이드 키스토어의 키로 감싸 보관하고 지문·얼굴 인증이 있을 때만 꺼낼 수 있습니다. |
| 구글 로그인 정보 (클라우드 동기화 사용 시) | 구글 드라이브 접근 허용 | 접근 토큰은 기기 메모리에만 두며(PC는 세션 저장소 포함) 디스크에 저장하지 않습니다. 앱은 `drive.appdata` 범위만 요청하므로 이용자의 다른 드라이브 파일에는 접근하지 않습니다. |
| QR 스캔 처리 정보 | 계정 추가 | PC: 이용자가 지정한 영역만 캡처해 기기 안에서 QR을 읽고 즉시 버립니다. 읽어 낸 주소(비밀키 포함)는 메모리에 최대 10분만 두었다가 추가·취소 시 삭제합니다. 안드로이드: 구글 플레이 서비스 스캐너가 카메라 영상을 기기 안에서 처리하고 앱은 스캔 결과만 받습니다. 카메라 권한은 요청하지 않습니다. |
| 백업 파일 | 백업·복원 | 이용자가 직접 만든 암호화 파일이며, 파일의 보관과 전달은 이용자의 책임입니다. 개발자는 이 파일에 접근할 수 없습니다. |

## 3. 14세 미만 아동의 개인정보에 관한 사항

앱은 14세 미만 아동을 대상으로 하지 않으며, 아동의 개인정보를 수집·처리하지 않습니다.

## 4. 개인정보의 처리 및 보유 기간

- OTP 계정 정보와 설정값: 이용자가 직접 삭제하거나 앱을 삭제할 때까지 기기에 남습니다.
- 클라우드 동기화 파일: 이용자가 연결 해제를 하거나 드라이브에서 삭제할 때까지 이용자 본인의 구글 드라이브 앱 전용 폴더에 남습니다.
- QR 스캔으로 읽은 주소: 메모리에서 최대 10분간만 유지되며, 추가·취소 시 즉시 삭제됩니다.
- 구글 접근 토큰: 발급 후 약 1시간 또는 세션 종료 시까지만 유효하며, 기기 메모리에만 둡니다.

## 5. 개인정보의 파기 절차 및 방법

- 앱 내 삭제: 각 앱의 보관소 영구 삭제 기능으로 모든 로컬 데이터를 지울 수 있습니다. 확장프로그램 제거·앱 삭제 시 기기의 데이터도 함께 사라집니다.
- 클라우드 파일: 연결 해제를 해도 드라이브에 남은 파일은 자동으로 지워지지 않습니다. 구글 드라이브의 앱 관리 설정에서 앱 데이터를 삭제할 수 있습니다.
- 백업 파일: 이용자가 보관하는 파일은 직접 삭제해야 합니다.

## 6. 개인정보의 제3자 제공에 관한 사항

개발자는 어떤 정보도 제3자에게 제공하지 않습니다. 클라우드 동기화를 켠 경우 암호화된 보관소 파일이 이용자 본인의 구글 드라이브 계정에 저장되는 것은 제3자 제공이 아니며, 개발자와 구글은 마스터 비밀번호 없이는 그 내용을 열 수 없습니다.

## 7. 개인정보 처리업무의 위탁에 관한 사항

개발자는 개인정보 처리업무를 외부에 위탁하지 않습니다.

## 8. 개인정보의 국외 수집 및 이전에 관한 사항

클라우드 동기화를 사용하지 않으면 개인정보가 국외로 이전되지 않습니다. 클라우드 동기화를 켠 경우, 암호화된 보관소 파일이 이용자의 구글 계정 설정에 따라 구글 서버(국외 포함)에 저장될 수 있으며, 이 경우 Google의 개인정보처리방침이 함께 적용됩니다. 파일은 마스터 비밀번호로 암호화되어 전송되므로 구글도 내용을 읽을 수 없습니다.

## 9. 개인정보의 안전성 확보조치에 관한 사항

1. 암호화: 보관소는 Argon2id로 키를 유도하고 AES-256-GCM으로 암호화합니다. 암호화에 쓰이는 형식 정보 전체를 인증 데이터에 묶어 변조를 탐지합니다.
2. 비밀번호 미저장: 마스터 비밀번호 자체는 어떤 저장소에도 쓰지 않습니다.
3. 화면 보호(안드로이드): 화면 캡처와 최근 앱 미리보기에서 OTP 번호가 보이지 않도록 막았습니다. 복사한 번호는 30초 뒤 클립보드에서 지웁니다.
4. 접근 최소화: 안드로이드는 인터넷과 생체 인증 권한만 사용하고, PC 확장은 저장소 권한과 선택 권한(클라우드 사용 시 identity, 구글 API 접근)만 요청합니다. 드라이브 권한은 앱 전용 폴더(`drive.appdata`) 하나로 한정합니다.
5. 전송 보호: 클라우드 파일 전송에는 HTTPS를 사용합니다.

## 10. 민감정보의 공개 가능성 및 비공개를 선택하는 방법

앱은 건강정보 등 민감정보를 처리하지 않습니다. OTP 비밀키는 암호화되어 기기 안에만 저장되며 공개하지 않습니다.

## 11. 가명정보 처리에 관한 사항

앱은 가명정보를 처리하지 않습니다.

## 12. 개인정보 자동 수집 장치의 설치·운영 및 거부에 관한 사항

앱은 쿠키, 웹 비콘, 광고 식별자(AD_ID) 등 개인정보를 자동으로 수집하는 장치를 사용하지 않습니다. 분석 도구와 광고 SDK도 사용하지 않습니다.

## 13. 정보주체와 법정대리인의 권리·의무 및 행사방법에 관한 사항

이용자는 언제든지 자신의 개인정보에 대해 열람·정정·삭제·처리 정지를 요청할 수 있습니다. 다만 개발자는 이용자의 정보를 서버에 보유하지 않으므로, 대부분의 권리는 앱 안에서 직접 행사할 수 있습니다.

- 열람·정정: 앱의 계정 목록에서 직접 확인하고 수정할 수 있습니다.
- 삭제: 앱의 보관소 영구 삭제, 계정 삭제, 앱 삭제를 통해 기기 데이터를 지울 수 있습니다. 클라우드 파일은 제5항의 방법으로 삭제합니다.
- 그 밖의 요청: 아래 문의처로 요청하시면 본인 확인 후 처리하되, 개발자가 보유하지 않은 정보에 대해서는 보유하지 않음을 안내드립니다.

## 14. 자동화된 결정에 관한 사항

앱은 자동화된 결정을 수행하지 않습니다.

## 15. 개인정보 보호책임자 및 문의처

- 개인정보 보호책임자: Donian (개인 개발자)
- 문의: GitHub Issues — https://github.com/Donian-kor/otp-vault/issues

## 16. 정보주체의 권익침해에 대한 구제방법

개인정보 침해로 인한 상담이나 피해 구제는 아래 기관에 문의할 수 있습니다.

- 개인정보침해 신고센터: https://privacy.kisa.or.kr
- 개인정보 분쟁조정위원회: https://www.kopico.go.kr
- 대검찰청 사이버수사과: https://www.spo.go.kr
- 경찰청 사이버수사국: https://ecrm.cyber.go.kr

## 17. 개인정보 처리방침의 변경에 관한 사항

이 방침이 변경되는 경우 시행일과 변경 내용을 갱신하여 공개합니다. 데이터 수집이나 전송이 추가되는 변경은 사전 고지와 동의 없이 적용하지 않습니다.

## 부록: 비밀번호에 관한 중요 안내

- **클라우드 보관소의 비밀번호는 마지막으로 비밀번호를 바꾼 기기의 비밀번호와 동일합니다.** 한 기기에서 비밀번호를 바꾸면 클라우드 보관소도 그 비밀번호로 교체되며, 다른 기기는 다음 동기화 때 새 비밀번호를 한 번 입력해야 열립니다.
- **기존 백업은 바뀐 비밀번호로 불러올 수 없습니다.** 비밀번호를 변경했다면 백업도 새 비밀번호로 다시 만들어야 합니다.
- **마스터 비밀번호를 잃어버리면 복구할 수 없습니다.** 개발자도 모르고, 구글 드라이브 동기화를 해도 비밀번호를 모르면 앱에 로그인할 수 없습니다. 마스터 비밀번호는 안전한 곳에 따로 기록해 두세요.

---

## English (summary)

**Donian OTP Vault Privacy Policy** — Effective: **2026-12-12** · Version: **0.12.1 or later** (browser extension and Android app)

OTP Vault does not collect or transmit any data to the developer. Everything is processed on your device, and sensitive information is stored encrypted with your master password (Argon2id → AES-256-GCM). Your master password is never stored.

- **Cloud sync (optional):** If you enable Google Drive sync, an encrypted vault file is stored in your own Drive app folder (`drive.appdata` scope only). Your password and keys are never uploaded; neither the developer nor Google can read the file. Access tokens are kept only in memory.
- **QR scanning:** On PC, only the region you select is captured and processed locally. On Android, the Google Play services code scanner processes camera frames on-device; the app receives only the result and no camera permission is requested.
- **No third parties:** No analytics, advertising, tracking, or data sale. No account sign-up with the developer.
- **Retention & deletion:** Data stays on your device until you delete it (in-app vault deletion covers local data; the cloud file remains in your Drive until you remove it there). Removing the app/extension erases local data.
- **Children:** Not directed at children; no personal data is collected from anyone.
- **Password loss:** The cloud vault password equals the password last set on whichever device changed it most recently. A backup made before a password change cannot be opened with the new password — make a new backup after changing your password. If you lose your master password, recovery is impossible; please keep it recorded somewhere safe.
- **Contact:** Donian — https://github.com/Donian-kor/otp-vault/issues
