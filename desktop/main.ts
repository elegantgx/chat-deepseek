import { run } from './main/app'

/**
 * 入口只做一件事：把 dist 目录交给组合根。
 * preload.js 与 renderer/index.html 都相对 dist 布局，拆模块后不能再用各模块自己的 __dirname。
 */
run(__dirname)
