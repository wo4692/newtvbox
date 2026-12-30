package com.github.tvbox.osc.util.focus;

/**
 * v3.1.27 全局输入源状态机：
 * <ul>
 *   <li>{@link #DPAD_MODE}：遥控器方向键 / OK / 返回 / 键盘；隐藏系统光标，仅保留真实焦点；</li>
 *   <li>{@link #MOUSE_MODE}：有效鼠标位移（8px / 100ms 飞鼠防抖）或左键 DOWN；显示光标，
 *       但 Hover 永不迁移真实焦点，焦点只由左键两步确认迁移。</li>
 * </ul>
 * 切模式只改变视觉门控与光标策略，绝不清除 {@code decor.findFocus()} 这一唯一焦点真值。
 */
public enum InputMode {
    DPAD_MODE,
    MOUSE_MODE
}
