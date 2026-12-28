/** 对齐 DeepSeek Harness ScrollFollow 的流式跟随控制器：优先响应用户上滑意图，避免被新 token 拉回底部。 */
export const FOLLOW_BOTTOM_THRESHOLD = 24;

export interface ScrollViewportLike {
  scrollTop: number;
  readonly scrollHeight: number;
  readonly clientHeight: number;
  scrollTo?: (options: ScrollToOptions) => void;
}

export class WorkspaceScrollFollow {
  private following = true;
  private lastTop = 0;
  private smoothUntil = 0;
  private touchStartY: number | undefined;

  constructor(private readonly threshold = FOLLOW_BOTTOM_THRESHOLD) {}

  get active(): boolean {
    return this.following;
  }

  /** 会话切换、发送新消息或点击「返回底部」时重新开启跟随。 */
  engage(element?: ScrollViewportLike): boolean {
    this.following = true;
    this.smoothUntil = 0;
    if (element) this.lastTop = element.scrollTop;
    return this.following;
  }

  /** 用户主动向上滚动、拖动滚动条、触摸上滑或按键上移时立刻解除跟随，并打断平滑滚动。 */
  detach(element?: ScrollViewportLike): boolean {
    const wasSmooth = Date.now() < this.smoothUntil;
    this.following = false;
    this.smoothUntil = 0;
    if (element) {
      this.lastTop = element.scrollTop;
      if (wasSmooth && element.scrollTo) {
        element.scrollTo({ top: element.scrollTop, behavior: 'instant' as ScrollBehavior });
      }
    }
    return this.following;
  }

  /** 滚轮向上任意像素立即脱离自动跟随。 */
  onWheel(deltaY: number, element?: ScrollViewportLike): boolean {
    if (deltaY < 0) return this.detach(element);
    return this.following;
  }

  onTouchStart(clientY: number | undefined): void {
    this.touchStartY = clientY;
  }

  /** 触屏手指向下拉（视图向上滚动）立即脱离自动跟随。 */
  onTouchMove(clientY: number | undefined, element?: ScrollViewportLike): boolean {
    if (this.touchStartY != null && clientY != null && clientY > this.touchStartY + 4) {
      return this.detach(element);
    }
    return this.following;
  }

  onTouchEnd(): void {
    this.touchStartY = undefined;
  }

  /** 鼠标点击滚动条或内容区时取消平滑滚动保护期，交还用户控制权。 */
  onPointerDown(element?: ScrollViewportLike): void {
    if (Date.now() < this.smoothUntil) {
      this.smoothUntil = 0;
      if (element?.scrollTo) {
        element.scrollTo({ top: element.scrollTop, behavior: 'instant' as ScrollBehavior });
      }
    }
    if (element) this.lastTop = element.scrollTop;
  }

  /** 方向键/翻页键向上阅读时立即脱离跟随。 */
  onKeydown(key: string, element?: ScrollViewportLike): boolean {
    if (key === 'ArrowUp' || key === 'PageUp' || key === 'Home') {
      return this.detach(element);
    }
    return this.following;
  }

  /** 仅在仍处于跟随状态时滚动到底部。 */
  scrollToBottom(element: ScrollViewportLike, smooth = false, now = Date.now()): boolean {
    if (!this.following) return false;
    const maxTop = Math.max(0, element.scrollHeight - element.clientHeight);
    this.lastTop = maxTop;
    if (smooth && element.scrollTo) {
      this.smoothUntil = now + 600;
      element.scrollTo({ top: maxTop, behavior: 'smooth' });
    } else {
      this.smoothUntil = 0;
      element.scrollTop = maxTop;
    }
    return true;
  }

  /** 响应原生 scroll 事件：向上移动立刻脱离，滑回真正底部（<=24px）才重新跟随；内容增高不误判脱离。 */
  onScroll(element: ScrollViewportLike, now = Date.now()): boolean {
    const top = element.scrollTop;
    const maxTop = Math.max(0, element.scrollHeight - element.clientHeight);
    const distance = maxTop - top;
    if (now < this.smoothUntil) {
      if (distance <= this.threshold) {
        this.smoothUntil = 0;
        this.following = true;
      }
      this.lastTop = top;
      return this.following;
    }
    if (top < this.lastTop - 2) {
      this.following = false;
    } else if (distance <= this.threshold) {
      this.following = true;
    }
    this.lastTop = top;
    return this.following;
  }
}
