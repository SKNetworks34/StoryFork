import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'

// Docker Compose에서는 브라우저가 /api를 Vite 개발 서버로 보내고,
// Vite는 콘텐츠 경로(작품·공개 장르 목록 등)는 Content로, 세계관·공개 세계관·공개 카드 카테고리(카드 첨부만 Content)는 World로,
// 신고·회원·관리자·작품·댓글·장르·크레딧·고객지원·공지·이벤트(관리자·공개)·대시보드·LLMOps·경고·작업 감시 운영 경로는 Operations로, 나머지(인증·CSRF·상태 확인)는 Core로 전달한다.
// 네이티브 기본 대상은 Core localhost:8080 / Content localhost:8081 / Operations localhost:8082 / World localhost:8083 / AI localhost:8000(집필 채팅 전송만)이다.
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  const usePolling = env.CHOKIDAR_USEPOLLING === 'true'

  return {
    plugins: [react(), tailwindcss()],
    // 발표용 목업(`--mode mockup`): 상대 경로·단일 JS/CSS로 묶고 scripts/inline-mockup.mjs가 한 HTML로 합칩니다.
    ...(mode === 'mockup' && {
      base: './',
      build: {
        outDir: 'dist/mockup',
        assetsInlineLimit: Number.MAX_SAFE_INTEGER,
        cssCodeSplit: false,
        rolldownOptions: { output: { codeSplitting: false } },
      },
    }),
    server: {
      host: env.VITE_DEV_SERVER_HOST || 'localhost',
      port: 5173,
      strictPort: true,
      watch: usePolling ? { usePolling: true, interval: 300 } : undefined,
      proxy: {
        '/mcp': {
          target: env.VITE_CONTENT_DEV_PROXY_TARGET || 'http://localhost:8081',
          changeOrigin: true,
        },
        '^/api/v1/world-studios/[^/]+/cards/[^/]+/attachments(?:/|\\?|$)': {
          target: env.VITE_CONTENT_DEV_PROXY_TARGET || 'http://localhost:8081',
          changeOrigin: true,
        },
        '^/api/v1/(?:world-studios|public/world-studios|public/card-categories)(?:/|\\?|$)': {
          target: env.VITE_WORLD_DEV_PROXY_TARGET || 'http://localhost:8083',
          changeOrigin: true,
        },
        '^/api/v1/(?:(?:(?:public/)?works|public/genres|image-generations|public/cover-references)(?:/|\\?|$)|me/storage-usage(?:\\?|$))': {
          target: env.VITE_CONTENT_DEV_PROXY_TARGET || 'http://localhost:8081',
          changeOrigin: true,
        },
        // 운영 공개 API는 신고·회원·관리자·작품(works)·댓글(comments)·장르(genres)·크레딧(credits)·세계관(world-studios)·카드 카테고리(card-categories)·독자 제보 열람(feedback-reports)·고객지원(support)·관리자 활동(admin/activities)·공지·이벤트 admin/public 경로와 대시보드·LLMOps·경고·작업 감시(dashboard·llmops·alerts·jobs)만 Operations로 보낸다(서비스 토큰용 공지·이벤트·문의 경로는 비노출).
        '^/api/v1/operations/(?:reports|members|admins|support|works|comments|admin/notices|public/notices|admin/events|public/events|admin/activities|dashboard|llmops|alerts|jobs|genres|credits|world-studios|card-categories|feedback-reports)(?:/|\\?|$)': {
          target: env.VITE_OPERATIONS_DEV_PROXY_TARGET || 'http://localhost:8082',
          changeOrigin: true,
        },
        // 집필 채팅 전송만 AI로 직접 연결한다(DEC-73). 대화 목록·이력·삭제 같은 나머지 채팅 API는 Content다.
        '^/api/v1/ai/works/[^/]+/chat/sessions/[^/]+/messages(?:/[0-9]+)?(?:\\?|$)': {
          target: env.VITE_AI_DEV_PROXY_TARGET || 'http://localhost:8000',
          changeOrigin: true,
        },
        '/api': {
          target: env.VITE_DEV_PROXY_TARGET || 'http://localhost:8080',
          changeOrigin: true,
        },
      },
    },
  }
})