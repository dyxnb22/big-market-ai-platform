/**
 * 轻量级全局类型化事件总线（Pub/Sub）。
 * 用于解耦各独立卡片（概览、钱包、抽屉、流水、AI 对话）间的数据同步与刷新通知。
 */

export type EventHandler<T = any> = (payload: T) => void;

export interface AppEventMap {
  'credit:updated': { balance: number; delta?: number; source?: string };
  'draw:completed': { awardId: number; awardTitle: string; activityId: string | number };
  'sign:completed': { date?: string; reward?: string };
  'history:refreshed': void;
  'chat:completed': { requestId: string; invocationId?: string; creditDeducted?: number };
}

export class TypedEventBus {
  private listeners = new Map<string, Set<EventHandler>>();

  on<K extends keyof AppEventMap>(event: K, handler: EventHandler<AppEventMap[K]>): () => void;
  on<T = any>(event: string, handler: EventHandler<T>): () => void;
  on(event: string, handler: EventHandler): () => void {
    if (!this.listeners.has(event)) {
      this.listeners.set(event, new Set());
    }
    this.listeners.get(event)!.add(handler);
    return () => this.off(event, handler);
  }

  off(event: string, handler: EventHandler): void {
    const set = this.listeners.get(event);
    if (set) {
      set.delete(handler);
      if (set.size === 0) {
        this.listeners.delete(event);
      }
    }
  }

  emit<K extends keyof AppEventMap>(event: K, payload: AppEventMap[K]): void;
  emit<T = any>(event: string, payload?: T): void;
  emit(event: string, payload?: unknown): void {
    const set = this.listeners.get(event);
    if (set) {
      set.forEach((handler) => {
        try {
          handler(payload);
        } catch (err) {
          console.error(`[EventBus] Error in handler for event "${event}":`, err);
        }
      });
    }
  }

  clear(): void {
    this.listeners.clear();
  }
}

export const eventBus = new TypedEventBus();

declare global {
  interface Window {
    EventBus: TypedEventBus;
  }
}

if (typeof window !== 'undefined') {
  window.EventBus = eventBus;
}
