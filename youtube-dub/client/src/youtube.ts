declare global {
  interface Window {
    YT?: any;
    onYouTubeIframeAPIReady?: () => void;
  }
}

let loader: Promise<any> | null = null;

export function loadYouTubeApi(): Promise<any> {
  if (typeof window === 'undefined') {
    return Promise.reject(new Error('Không có môi trường trình duyệt.'));
  }
  if (window.YT && typeof window.YT.Player === 'function') {
    return Promise.resolve(window.YT);
  }
  if (loader) return loader;

  loader = new Promise((resolve, reject) => {
    let settled = false;
    let poll = 0;
    let deadline = 0;

    const cleanupTimers = () => {
      if (poll) window.clearInterval(poll);
      if (deadline) window.clearTimeout(deadline);
    };
    const finish = (error?: Error) => {
      if (settled) return;
      settled = true;
      cleanupTimers();
      if (error) {
        loader = null;
        reject(error);
      } else if (window.YT && typeof window.YT.Player === 'function') {
        resolve(window.YT);
      } else {
        loader = null;
        reject(new Error('YouTube IFrame API chưa sẵn sàng.'));
      }
    };

    const previous = window.onYouTubeIframeAPIReady;
    window.onYouTubeIframeAPIReady = () => {
      try {
        previous?.();
      } catch {
        // bỏ qua callback cũ
      }
      finish();
    };

    // Nếu lần trước script tải lỗi, thay bằng thẻ mới để thử lại.
    document
      .querySelectorAll('script[data-yt-iframe-api]')
      .forEach((node) => node.remove());

    const script = document.createElement('script');
    script.dataset.ytIframeApi = '1';
    script.src = 'https://www.youtube.com/iframe_api';
    script.async = true;
    script.onerror = () => {
      finish(
        new Error(
          'Không tải được YouTube IFrame API. Kiểm tra kết nối mạng hoặc tải file lên thay thế.',
        ),
      );
    };
    document.head.appendChild(script);

    poll = window.setInterval(() => {
      if (window.YT && typeof window.YT.Player === 'function') finish();
    }, 200);
    deadline = window.setTimeout(() => {
      if (!settled) {
        finish(
          new Error(
            'Tải YouTube IFrame API quá lâu. Kiểm tra mạng (hoặc chặn YouTube) rồi thử lại.',
          ),
        );
      }
    }, 20_000);
  });

  return loader;
}
