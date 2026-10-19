import { describe, it, expect, beforeEach, vi } from 'vitest';
import { calculateWheelRotation, isRandomCreditAward, isMetricPlaceholder } from '../../big-market-web/src/console-shared';
import { TypedEventBus } from '../../big-market-web/src/event-bus';

describe('转盘角度计算（calculateWheelRotation）', () => {
  it('奖品数为 0 时返回当前角度', () => {
    expect(calculateWheelRotation(100, 0, 0)).toBe(100);
  });

  it('8 个奖品时，每扇区 45 度，第 0 个奖品扇区中心落在 337.5 度偏移', () => {
    const rot = calculateWheelRotation(0, 0, 8, 4);
    expect(rot).toBe(1777.5);
  });

  it('连续多次抽奖的角度单调递增并以 5760 度取模', () => {
    let current = 0;
    const r1 = calculateWheelRotation(current, 1, 8, 4);
    expect(r1).toBeGreaterThan(current);
    current = r1;
    const r2 = calculateWheelRotation(current, 3, 8, 4);
    expect(r2).toBeGreaterThan(current);
  });

  it('6 个奖品时，指针中心正确对齐', () => {
    const rot = calculateWheelRotation(0, 2, 6, 2);
    expect(rot).toBe((2 * 360 + 210) % 5760);
  });
});

describe('工具函数验证（console-shared.ts）', () => {
  it('isRandomCreditAward 正确识别随机积分奖品', () => {
    expect(isRandomCreditAward('随机积分 10-50')).toBe(true);
    expect(isRandomCreditAward('神秘随机积分礼包')).toBe(true);
    expect(isRandomCreditAward('MacBook Pro')).toBe(false);
    expect(isRandomCreditAward(null)).toBe(false);
  });

  it('isMetricPlaceholder 正确识别占位符', () => {
    expect(isMetricPlaceholder('-')).toBe(true);
    expect(isMetricPlaceholder('—')).toBe(true);
    expect(isMetricPlaceholder('加载中...')).toBe(true);
    expect(isMetricPlaceholder('100')).toBe(false);
    expect(isMetricPlaceholder(null)).toBe(true);
  });
});

describe('TypedEventBus 发布订阅总线', () => {
  let bus: TypedEventBus;

  beforeEach(() => {
    bus = new TypedEventBus();
  });

  it('能够成功注册监听器并接收发布的事件', () => {
    const fn = vi.fn();
    bus.on('credit:updated', fn);

    bus.emit('credit:updated', { balance: 250, delta: 50 });
    expect(fn).toHaveBeenCalledTimes(1);
    expect(fn).toHaveBeenCalledWith({ balance: 250, delta: 50 });
  });

  it('调用返回的注销函数后不再接收事件', () => {
    const fn = vi.fn();
    const unsubscribe = bus.on('test:event', fn);

    bus.emit('test:event', 'first');
    expect(fn).toHaveBeenCalledTimes(1);

    unsubscribe();
    bus.emit('test:event', 'second');
    expect(fn).toHaveBeenCalledTimes(1);
  });

  it('某个监听器报错时不会打断后续监听器的执行', () => {
    const errorFn = vi.fn().mockImplementation(() => {
      throw new Error('Handler crashed');
    });
    const normalFn = vi.fn();

    bus.on('safe:event', errorFn);
    bus.on('safe:event', normalFn);

    bus.emit('safe:event', { ok: true });
    expect(errorFn).toHaveBeenCalled();
    expect(normalFn).toHaveBeenCalledWith({ ok: true });
  });
});
