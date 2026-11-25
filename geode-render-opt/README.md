# Mobile Render Optimizer (Geode 모드)

지오메트리 대쉬 모바일(안드로이드)용 렌더링 최적화 Geode 모드입니다. 레벨을 플레이하는 동안에만 적용되고 메뉴 화면은 건드리지 않습니다.

## 기능 (모드 설정에서 켜고 끌 수 있음)

| 설정 | 기본값 | 설명 |
|---|---|---|
| Force Low Detail Mode | 켜짐 | LDM을 지원하는 레벨에서 자동으로 LDM 적용. 레벨에서 나가면 원래 선택으로 되돌림 |
| Disable particles | 꺼짐 | 레벨 안의 파티클을 전부 숨김 |
| Particles per emitter | 30 | 파티클 이미터 하나당 최대 파티클 수 (0 = 제한 없음) |
| Hide player trail | 꺼짐 | 플레이어 트레일(모션 스트릭) 숨김 |
| FPS cap in levels | 0 | 레벨 중 FPS 제한 (0 = 게임 설정 그대로). 배터리·발열 감소용 |

## 빌드

`geode-render-opt/` 를 바꿔서 푸시하거나 Actions 탭에서 **Build Geode mod (Mobile Render Optimizer)** 를 수동 실행하면
Android64/Android32용 `.geode` 파일이 **Build Output** 아티팩트로 나옵니다.

로컬 빌드: Geode CLI와 SDK, Android NDK를 설치한 뒤

```sh
cd geode-render-opt
geode build -p android64
```

## 설치

빌드된 `seung2524.mobile-render-opt.geode` 를 폰의 Geode `mods` 폴더에 넣거나,
Geode 런처에서 파일로 설치합니다.

## 주의

`mod.json` 의 `geode`/`gd` 버전은 폰에 설치된 Geode와 GD 버전에 맞춰야 합니다.
