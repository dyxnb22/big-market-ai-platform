/**
 * 控制台页共享纯函数（app.js 渐进 TS 化）。
 *
 * app.js 是无模块系统的页面控制器；这里以 window.ConsoleShared 桥接，
 * 使纯函数可被 TypeScript 检查并单测，后续区块按此模式逐步迁入。
 */
export const AWARD_STATE_LABEL: Record<string, string> = {
  create: "发放中",
  completed: "发放已接管",
  complete: "发放已接管",
  fail: "发放失败",
};

export function formatTime(ts: number | string | null | undefined): string {
  if (ts == null) return "时间待确认";
  const date = new Date(ts);
  return isNaN(date.getTime()) ? "时间待确认" : date.toLocaleString();
}

export function isRandomCreditAward(title: string | null | undefined): boolean {
  return !!title && String(title).indexOf("随机积分") >= 0;
}

/** 指标位是否仍是占位文案（"--"、空、"加载中"），决定是否可无痕覆写。 */
export function isMetricPlaceholder(text: string | null | undefined): boolean {
  if (text == null) return true;
  const t = String(text).trim();
  return t === "" || t === "-" || t === "—" || t === "加载中" || t === "加载中...";
}

/** 将同一文案镜像到页面所有匹配选择器的元素（响应式布局的多副本节点）。 */
export function mirror(selector: string, value: string): void {
  document.querySelectorAll(selector).forEach((el) => { (el as HTMLElement).textContent = value; });
}

export function readJson<T>(key: string, fallback: T): T {
  try {
    const v = localStorage.getItem(key);
    return v ? (JSON.parse(v) as T) : fallback;
  } catch {
    return fallback;
  }
}

export function chatKeyFor(userId: string | null | undefined): string {
  return "lucky-draw-chats-" + (userId || "anon");
}

export interface ChatConversation {
  id: string;
  title: string;
  messages: unknown[];
}

export interface ChatState {
  activeId: string;
  conversations: ChatConversation[];
}

export function defaultChats(): ChatState {
  const id = crypto.randomUUID();
  return { activeId: id, conversations: [{ id, title: "新的对话", messages: [] }] };
}

/**
 * 计算大转盘目标角度（保持旋转累加与指针中心对齐）。
 */
export function calculateWheelRotation(
  currentRotation: number,
  targetIndex: number,
  totalAwards: number,
  extraTurns = 4
): number {
  if (totalAwards <= 0) return currentRotation;
  const seg = 360 / totalAwards;
  const turnsDeg = extraTurns * 360;
  const targetOffset = 360 - targetIndex * seg - seg / 2;
  return (currentRotation + turnsDeg + targetOffset) % 5760;
}

/**
 * Apple 风格轻量级庆祝微光动效，在转盘抽中奖品时灵动绽放。
 */
export function fireConfetti(anchorElement?: HTMLElement | null): void {
  if (typeof document === "undefined") return;
  const canvas = document.createElement("canvas");
  const rect = anchorElement?.getBoundingClientRect() || {
    left: window.innerWidth / 2 - 160,
    top: window.innerHeight / 2 - 160,
    width: 320,
    height: 320,
  };
  canvas.style.position = "fixed";
  canvas.style.left = `${rect.left}px`;
  canvas.style.top = `${rect.top}px`;
  canvas.style.width = `${rect.width}px`;
  canvas.style.height = `${rect.height}px`;
  canvas.style.pointerEvents = "none";
  canvas.style.zIndex = "999";
  canvas.width = rect.width;
  canvas.height = rect.height;
  document.body.appendChild(canvas);

  const ctx = canvas.getContext("2d");
  if (!ctx) {
    canvas.remove();
    return;
  }

  // Apple 庆典色板：香槟金、曜石金、冰蓝、铂金与极光翠
  const colors = ["#fbbf24", "#f59e0b", "#d97706", "#38bdf8", "#0071e3", "#ffffff", "#10b981"];
  const particles: Array<{
    x: number;
    y: number;
    vx: number;
    vy: number;
    size: number;
    color: string;
    rotation: number;
    vRot: number;
    shape: number; // 0: ribbon, 1: circle, 2: diamond star
  }> = [];

  const cx = canvas.width / 2;
  const cy = canvas.height / 2;
  const count = 52;

  for (let i = 0; i < count; i++) {
    const angle = (Math.PI * 2 * i) / count + (Math.random() - 0.5) * 0.4;
    const speed = 2.5 + Math.random() * 5.5;
    particles.push({
      x: cx,
      y: cy,
      vx: Math.cos(angle) * speed,
      vy: Math.sin(angle) * speed - 1.8,
      size: 3.5 + Math.random() * 4,
      color: colors[Math.floor(Math.random() * colors.length)],
      rotation: Math.random() * 360,
      vRot: (Math.random() - 0.5) * 8,
      shape: Math.floor(Math.random() * 3),
    });
  }

  let startTime: number | null = null;
  const duration = 1350;

  function render(now: number) {
    if (!startTime) startTime = now;
    const elapsed = now - startTime;
    if (elapsed > duration) {
      canvas.remove();
      return;
    }
    const progress = elapsed / duration;
    const fade = Math.max(0, 1 - Math.pow(progress, 1.5));
    ctx!.clearRect(0, 0, canvas.width, canvas.height);

    for (const p of particles) {
      p.x += p.vx;
      p.y += p.vy;
      p.vx *= 0.97;
      p.vy *= 0.97;
      p.vy += 0.14; // 微重力
      p.rotation += p.vRot;

      ctx!.save();
      ctx!.translate(p.x, p.y);
      ctx!.rotate((p.rotation * Math.PI) / 180);
      ctx!.fillStyle = p.color;
      ctx!.globalAlpha = fade;

      if (p.shape === 0) {
        // 轻盈纸片微缩翻转
        const flip = Math.cos(elapsed * 0.008 + p.size);
        ctx!.scale(flip, 1);
        ctx!.fillRect(-p.size / 2, -p.size * 0.6, p.size, p.size * 1.2);
      } else if (p.shape === 1) {
        // 柔光微圆粒
        ctx!.beginPath();
        ctx!.arc(0, 0, p.size * 0.6, 0, Math.PI * 2);
        ctx!.fill();
      } else {
        // 钻石四角星
        const s = p.size * 0.8;
        ctx!.beginPath();
        ctx!.moveTo(0, -s);
        ctx!.lineTo(s * 0.35, 0);
        ctx!.lineTo(0, s);
        ctx!.lineTo(-s * 0.35, 0);
        ctx!.closePath();
        ctx!.fill();
      }
      ctx!.restore();
    }
    requestAnimationFrame(render);
  }
  requestAnimationFrame(render);
}

declare global {
  interface Window {
    ConsoleShared: {
      AWARD_STATE_LABEL: Record<string, string>;
      formatTime: typeof formatTime;
      isRandomCreditAward: typeof isRandomCreditAward;
      isMetricPlaceholder: typeof isMetricPlaceholder;
      mirror: typeof mirror;
      readJson: typeof readJson;
      chatKeyFor: typeof chatKeyFor;
      defaultChats: typeof defaultChats;
      calculateWheelRotation: typeof calculateWheelRotation;
      fireConfetti: typeof fireConfetti;
    };
  }
}

window.ConsoleShared = {
  AWARD_STATE_LABEL, formatTime, isRandomCreditAward,
  isMetricPlaceholder, mirror, readJson, chatKeyFor, defaultChats,
  calculateWheelRotation, fireConfetti,
};
