# OTP Vault 개인정보처리방침 / Privacy Policy

시행일 / Effective: **2026-11-27** · 적용 버전 / Version: **0.5.0 이상**

---

## 한국어

### 한 줄 요약
OTP Vault는 **어떤 데이터도 수집하거나 외부로 전송하지 않습니다.** 모든 데이터는 사용자의 브라우저 안에서만 처리되고, 중요한 정보는 암호화되어 저장됩니다.

### 1. 처리하는 정보와 저장 방식 (모두 이 브라우저 안)
| 정보 | 용도 | 저장 방식 |
|---|---|---|
| OTP 계정 정보(서비스 이름, 계정 이름, 비밀키, 방식·자릿수·주기·카운터, 즐겨찾기) | 인증번호를 만들어 보여 주기 위해 | 사용자의 마스터 비밀번호로 암호화(Argon2id → AES-256-GCM)하여 이 확장프로그램 전용 저장소(`storage.local`)에 저장 |
| 설정(자동 잠금 시간, 정렬, 백업 알림 주기 등), 마지막 백업 시각 | 기능 설정 | 암호화하지 않은 채 같은 저장소에 저장 (비밀 정보 아님) |
| 마스터 비밀번호 | 보관소 잠금 해제 | **저장하지 않습니다.** |
| 암호 키(선택 기능 "잠금 해제 유지"를 켠 경우만) | 비밀번호를 다시 묻지 않기 위해 | 디스크가 아닌 브라우저 메모리(`storage.session`)에만 두며, 잠금·기간 만료·브라우저 종료 시 삭제 |

### 2. 수집·전송·공유
- 개발자나 제3자의 서버로 **어떤 정보도 보내지 않습니다.** 서버, 계정 가입, 분석 도구, 광고, 추적, 원격 코드가 없습니다.
- 정보를 **판매하거나 제3자와 공유하지 않으며**, 광고나 신용 평가 등 다른 목적에 사용하지 않습니다.
- 브라우저 계정 동기화(Chrome Sync, Firefox Sync 등)에 데이터를 올리지 않습니다(`storage.sync` 미사용).

### 3. 화면 캡처 (선택 기능: "화면에서 QR 영역 드래그하기")
- 사용자가 버튼을 누르고 화면에서 영역을 드래그했을 때**만** 현재 탭의 보이는 화면을 한 번 캡처합니다. 항상 감시하거나 자동으로 캡처하지 않습니다.
- 캡처한 화면에서 **사용자가 지정한 영역만** 잘라 QR 코드를 읽는 데 쓰고 곧 버립니다. 파일로 저장하거나 전송하지 않습니다.
- 읽어 낸 `otpauth://` 주소(비밀키 포함)는 브라우저 메모리에 **최대 10분** 두었다가, 사용자가 "추가" 또는 "취소"를 누르면 즉시 삭제합니다. 계정은 마스터 비밀번호로 잠금을 푼 화면에서만 추가됩니다.
- 이 기능이 웹페이지에 넣는 스크립트는 페이지의 내용·쿠키를 읽지 않고, 사용자가 드래그한 좌표만 확장프로그램으로 보냅니다.

### 4. 요청하는 브라우저 권한
| 권한 | 이유 |
|---|---|
| `storage` | 암호화된 보관소와 설정을 저장 |
| `activeTab` | 사용자가 "화면에서 QR 가져오기"를 눌렀을 때 **그 탭만** 한 번 캡처 (모든 사이트 접근 권한은 요청하지 않음) |
| `scripting` | 같은 순간에 그 탭에 영역 선택 화면을 표시 |

### 5. 백업 파일
사용자가 직접 "내보내기"를 눌러 만드는 **암호화된 파일**입니다. 파일의 보관과 전달은 사용자의 책임이며, 개발자는 이 파일에 접근할 수 없습니다. 마스터 비밀번호를 잊으면 복구할 수 없습니다.

### 6. 보관 기간과 삭제
- 데이터는 사용자가 삭제할 때까지 이 브라우저에 남습니다.
- 잠금 화면의 "비밀번호를 잊었나요?"에서 보관소를 영구 삭제할 수 있고, **확장프로그램을 제거하거나 브라우저 프로필을 삭제하면 모든 데이터가 사라집니다.**
- 개발자는 데이터를 보유하지 않으므로 별도의 삭제 요청 절차가 필요하지 않습니다.

### 7. 아동
이 프로그램은 아동을 대상으로 하지 않으며 어떤 이용자의 정보도 수집하지 않습니다.

### 8. 방침의 변경
방침이 바뀌면 이 문서와 시행일을 갱신합니다. 데이터 수집이나 전송이 추가되는 변경은 사전 고지와 동의 없이 적용하지 않습니다.

### 9. 문의
[연락처 이메일 또는 GitHub Issues 주소를 여기에 적으세요]

---

## English

### Summary
OTP Vault **does not collect or transmit any data.** Everything is processed inside your browser, and sensitive information is stored encrypted.

### 1. What is processed and how it is stored (all inside this browser)
| Information | Purpose | Storage |
|---|---|---|
| OTP account data (service name, account name, secret key, type/digits/period/counter, favorite flag) | Generate and show one-time codes | Encrypted with your master password (Argon2id → AES-256-GCM) in the extension's own storage (`storage.local`) |
| Settings (auto-lock time, sorting, backup-reminder interval, etc.) and the last-backup timestamp | Feature settings | Stored unencrypted in the same storage (not secret) |
| Master password | Unlock the vault | **Never stored** |
| Encryption key (only if the optional "keep unlocked" setting is on) | Avoid re-asking for the password | Held only in browser memory (`storage.session`, not on disk); cleared on lock, expiry, or browser exit |

### 2. Collection, transmission, sharing
- **No information is sent** to the developer or to any third party. There is no server, no sign-up, no analytics, no advertising, no tracking and no remote code.
- Information is **never sold or shared**, and is not used for advertising, credit decisions, or any unrelated purpose.
- Data is not placed in browser account sync (`storage.sync` is not used).

### 3. Screen capture (optional feature: "Drag-select QR on screen")
- The visible area of the current tab is captured once, **only** after you press the button and drag a region. It never monitors or captures automatically.
- **Only the region you selected** is cropped from that capture and used to read the QR code, then discarded. It is not saved or transmitted.
- The decoded `otpauth://` address (which contains the secret key) is kept in browser memory for **at most 10 minutes** and is deleted as soon as you press "Add" or "Cancel". Accounts are added only on the screen where you have unlocked the vault with your master password.
- The script placed on the web page does not read page content or cookies; it only sends the coordinates you dragged to the extension.

### 4. Permissions requested
| Permission | Why |
|---|---|
| `storage` | Store the encrypted vault and settings |
| `activeTab` | Capture **only that tab**, once, when you press "Scan QR from screen" (no all-sites access is requested) |
| `scripting` | Show the region-selection overlay on that tab at that moment |

### 5. Backup files
A backup is an **encrypted file** you create yourself with "Export". You are responsible for keeping and moving it; the developer cannot access it. A forgotten master password cannot be recovered.

### 6. Retention and deletion
- Data stays in this browser until you delete it.
- You can permanently delete the vault from the lock screen ("Forgot your password?"), and **removing the extension or deleting the browser profile erases all data.**
- The developer holds no data, so no separate deletion-request procedure is needed.

### 7. Children
This software is not directed at children and collects no information from any user.

### 8. Changes
If this policy changes, this document and its effective date will be updated. Any change that adds data collection or transmission will not be applied without prior notice and consent.

### 9. Contact
[Put your contact e-mail or GitHub Issues URL here]
