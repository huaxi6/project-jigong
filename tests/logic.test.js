'use strict';
/* 项目记工逻辑测试：node ~/workspace/jigong-apk/tests/logic.test.js */
const assert = require('assert');
const L = require('../www/app.js');
let n = 0;
function eq(a, b, msg) { assert.strictEqual(a, b, msg + ` (got ${a}, want ${b})`); n++; }
function ok(c, msg) { assert.ok(c, msg); n++; }

/* 默认标准（截图） */
const dian = L.defaultStd('dian'), bao = L.defaultStd('bao');
eq(dian.hours, 8, '点工8小时'); eq(dian.price, 500, '点工500元'); eq(dian.otHours, 6, '点工加班6小时折1工');
eq(bao.hours, 8, '包工8小时'); eq(bao.price, 260, '包工260元'); eq(bao.otHours, 6, '包工加班6小时折1工');

/* 点工金额：上班个工 + 加班折工 */
eq(L.workAmount(dian, 1, 0), 500, '点工1个工=500');
eq(L.workAmount(dian, 1, 6), 1000, '点工1工+加班6小时=1000');
eq(L.workAmount(dian, 1, 3), 750, '点工1工+加班3小时=750');
eq(L.workAmount(dian, 0.5, 0), 250, '点工半个工=250');
eq(L.workAmount(dian, 0, 6), 500, '只加班6小时=500');
eq(L.workAmount(bao, 1, 6), 520, '包工1工+加班6小时=520');
eq(L.workAmount(bao, 2, 3), 650, '包工2工+加班3小时=650');
/* 按小时算加班 */
const dianHour = { hours: 8, price: 500, otHours: 6, otMode: 'hour', otHourPrice: 100 };
eq(L.workAmount(dianHour, 1, 2), 700, '加班按小时100元×2=700');
/* 按小时上班折个工 */
eq(L.gongFromHours(dian, 8), 1, '8小时=1个工');
eq(L.gongFromHours(dian, 4), 0.5, '4小时=0.5个工');
eq(L.workAmount(dian, L.gongFromHours(dian, 12), 0), 750, '上班12小时折1.5工=750');
/* 工量 */
eq(L.liangAmount(10, 35), 350, '工量10×35=350');
eq(L.liangAmount(2.5, 80), 200, '工量2.5×80=200');
eq(L.liangAmount(0, 80), 0, '工量0数量=0');

/* 统计汇总 + 未结算 */
const p1 = L.makeProject('银川1', 'personal', 1000);
const p2 = L.makeProject('班组A', 'team', 2000);
const recs = [
  { id: '1', projectId: p1.id, date: '2026-12-01', kind: 'dian', amount: 1000, workGong: 1, otHours: 6 },
  { id: '2', projectId: p1.id, date: '2026-12-02', kind: 'bao', amount: 260, workGong: 1, otHours: 0 },
  { id: '3', projectId: p1.id, date: '2026-12-03', kind: 'liang', amount: 350 },
  { id: '4', projectId: p1.id, date: '2026-12-04', kind: 'jie', amount: 500 },
  { id: '5', projectId: p1.id, date: '2026-12-05', kind: 'jiesuan', amount: 200 },
  { id: '6', projectId: p1.id, date: '2026-11-15', kind: 'dian', amount: 500, workGong: 1, otHours: 0 },
  { id: '7', projectId: p2.id, date: '2026-12-06', kind: 'dian', amount: 500, workGong: 1, otHours: 0 }
];
const dec = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'] });
eq(dec.wage, 2110, '12月工钱=1000+260+350+500');
eq(dec.dian.amount, 1500, '12月点工'); eq(dec.dian.gong, 2, '12月点工个工'); eq(dec.dian.ot, 6, '12月点工加班');
eq(dec.bao.amount, 260, '12月包工'); eq(dec.liang.amount, 350, '12月工量'); eq(dec.liang.count, 1, '工量笔数');
eq(dec.jie.amount, 500, '借支'); eq(dec.jiesuan.amount, 200, '结算');
eq(dec.unsettled, 2610 - 700, '未结算=累计工钱2610-借支500-结算200（不受月份限制）');
eq(dec.byProject[p1.id].wage, 1610, '按项目 p1 工钱');
eq(dec.byProject[p1.id].unsettled, 1610 - 700, '按项目 p1 未结算（范围内）');
eq(dec.byProject[p2.id].wage, 500, '按项目 p2 工钱');

/* 筛选：记工类型 / 项目类型 */
const onlyDian = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], kind: 'dian' });
eq(onlyDian.wage, 1500, '只看点工工钱'); eq(onlyDian.jie.amount, 0, '只看点工时借支不计');
const onlyTeam = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectType: 'team' });
eq(onlyTeam.wage, 500, '只看班组工钱'); eq(onlyTeam.unsettled, 500, '只看班组未结算');
/* 单个项目筛选（日历选择项目 / 统计单选） */
const onlyP1 = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p1.id });
eq(onlyP1.wage, 1610, '只看银川1工钱'); eq(onlyP1.dian.gong, 1, '只看银川1个工');
eq(onlyP1.dian.ot, 6, '只看银川1加班'); eq(onlyP1.liang.count, 1, '只看银川1工量笔数');
eq(onlyP1.unsettled, 2110 - 700, '只看银川1未结算=累计2110-借支结算700');
const onlyP2 = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p2.id });
eq(onlyP2.wage, 500, '只看班组A工钱'); eq(onlyP2.jie.amount, 0, '只看班组A借支为0');
eq(onlyP2.unsettled, 500, '只看班组A未结算');
const p1Dian = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p1.id, kind: 'dian' });
eq(p1Dian.wage, 1000, '银川1+点工组合筛选');
const noProj = L.summarize(recs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: '不存在' });
eq(noProj.wage, 0, '不存在的项目工钱0');
const all = L.summarize(recs, [p1, p2], {});
eq(all.wage, 2610, '全部时间工钱');

/* 日期范围预设 */
eq(JSON.stringify(L.monthRange(2026, 12)), JSON.stringify(['2026-12-01', '2026-12-31']), '12月范围');
eq(JSON.stringify(L.monthRange(2026, 2)), JSON.stringify(['2026-02-01', '2026-02-28']), '2月范围');
eq(JSON.stringify(L.presetRange('month', new Date(2026, 11, 31))), JSON.stringify(['2026-12-01', '2026-12-31']), '本月预设');
eq(JSON.stringify(L.presetRange('lastMonth', new Date(2027, 0, 15))), JSON.stringify(['2026-12-01', '2026-12-31']), '上月跨年');
eq(JSON.stringify(L.presetRange('year', new Date(2026, 5, 1))), JSON.stringify(['2026-01-01', '2026-12-31']), '今年预设');
eq(L.presetRange('all', new Date()), null, '全部预设为null');

/* 50 项目上限 */
eq(L.MAX_PROJECTS, 50, '上限50');
ok(L.canAddProject(new Array(49)), '49个可再建');
ok(!L.canAddProject(new Array(50)), '50个不可再建');
ok(!L.canAddProject(new Array(51)), '51个不可再建');

/* 金额格式/隐藏 */
eq(L.fmtMoney(500), '500', '整数金额');
eq(L.fmtMoney(83.33), '83.33', '小数金额');
eq(L.fmtMoney(500, true), '****', '隐藏金额');
eq(L.JIE_CATS.length, 12, '借支分类12项');
eq(L.JIE_CATS[0], '工资', '借支分类首项');

/* PDF 工资表每日汇总 */
const pdfRecs = [
  { id: 'a', projectId: p1.id, date: '2026-12-31', kind: 'dian', amount: 750, workGong: 1, otHours: 3, createdAt: 1 },
  { id: 'b', projectId: p1.id, date: '2026-12-31', kind: 'bao', amount: 390, workGong: 1, otHours: 3, createdAt: 2 },
  { id: 'c', projectId: p1.id, date: '2026-12-31', kind: 'liang', amount: 350, name: '砌砖', qty: 10, unit: '㎡', unitPrice: 35, createdAt: 3 },
  { id: 'd', projectId: p1.id, date: '2026-12-31', kind: 'jie', amount: 500, category: '生活费', note: '预支', createdAt: 4 },
  { id: 'e', projectId: p1.id, date: '2026-12-30', kind: 'dian', amount: 500, workGong: 1, otHours: 0, createdAt: 5 },
  { id: 'f', projectId: p1.id, date: '2026-12-30', kind: 'jiesuan', amount: 1000, createdAt: 6 },
  { id: 'g', projectId: p2.id, date: '2026-12-31', kind: 'dian', amount: 500, workGong: 1, otHours: 0, createdAt: 7 }
];
const decRows = L.dailyRows(pdfRecs, [p1, p2],
  { range: ['2026-12-01', '2026-12-31'], projectId: p1.id, fillDays: true });
eq(decRows.length, 31, 'PDF全月逐日31行');
eq(decRows[0].date, '2026-12-01', 'PDF首行12月1日');
eq(decRows[0].hasWork, false, '没记工的日子为空行');
eq(decRows[0].wage, 0, '空行工资0（显示—）');
const d31 = decRows[30];
eq(d31.date, '2026-12-31', 'PDF末行12月31日');
eq(d31.weekday, '周四', '2026-12-31是周四');
eq(d31.gong, 2, '同日点工+包工个工合并=2');
eq(d31.ot, 6, '同日加班合并=6小时');
eq(d31.wage, 1490, '当日工资=点工750+包工390+工量350，借支不计');
eq(d31.jie, 500, '借支单独计');
ok(d31.notes.join('；').includes('工量 砌砖'), '备注含工量明细');
ok(!d31.notes.join('；').includes('借支'), '显示版PDF备注不含借支');
ok(!d31.notes.join('；').includes('生活费'), '显示版PDF备注不含借支分类');
ok(d31.notes.join('；').includes('预支'), '备注含记录备注');
const d30 = decRows[29];
eq(d30.wage, 500, '结算不计入当日工资');
eq(d30.jiesuan, 1000, '结算单独计');
const decTotals = L.dailyTotals(decRows);
eq(decTotals.gong, 3, '合计上班3个工');
eq(decTotals.ot, 6, '合计加班6小时');
eq(decTotals.wage, 1990, '合计工资1990');
eq(decTotals.liangCount, 1, '合计工量1笔');
const decSum = L.summarize(pdfRecs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p1.id });
eq(decTotals.wage, decSum.wage, 'PDF合计与统计汇总工钱一致');
eq(decTotals.gong, decSum.dian.gong + decSum.bao.gong, 'PDF合计个工与汇总一致');
/* 全部项目模式：合并并带项目名 */
const allRows = L.dailyRows(pdfRecs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], fillDays: true });
eq(allRows[30].wage, 1990, '全部项目当日工资含班组A');
eq(allRows[30].gong, 3, '全部项目当日个工合并');
ok(allRows[30].projects.includes('银川1') && allRows[30].projects.includes('班组A'), '全部项目行带项目名');
/* 统计筛选：只看点工 / 跨月只列有记录日期 */
const dianRows = L.dailyRows(pdfRecs, [p1, p2], { kind: 'dian', fillDays: false });
eq(dianRows.length, 2, '只看点工两天有记录（同日两项目合并）');
eq(L.dailyTotals(dianRows).wage, 1750, '只看点工工资=750+500+500');
const noFill = L.dailyRows(pdfRecs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p1.id });
eq(noFill.length, 2, '不填满时只列有记录的2天');
eq(L.weekdayOf('2026-12-01'), '周二', '2026-12-01是周二');
/* v1.0.5 隐藏工资：备注抹金额 + 汇总只留个工/加班 */
ok(!d31.notesHidden.join('；').includes('¥'), '隐藏版备注无¥');
ok(!/\d+(\.\d+)?\s*元/.test(d31.notesHidden.join('；')), '隐藏版备注无金额元');
ok(d31.notesHidden.join('；').includes('工量 砌砖 10㎡'), '隐藏版工量保留名称数量单位');
ok(!d31.notesHidden.join('；').includes('借支'), '隐藏版PDF备注不含借支');
ok(!d31.notesHidden.join('；').includes('生活费'), '隐藏版PDF备注不含借支分类');
ok(d30.notesHidden.join('；').includes('结算') && !d30.notesHidden.join('；').includes('1000'), '隐藏版结算无金额');
eq(L.stripMoneyText('工量 砌砖 10㎡×35元=¥350'), '工量 砌砖 10㎡', 'stripMoneyText工量');
eq(L.stripMoneyText('借支 ¥500（生活费）'), '借支（生活费）', 'stripMoneyText借支');
eq(L.stripMoneyText('预支生活费'), '预支生活费', 'stripMoneyText保留普通备注');
ok(!L.stripMoneyText('工资 500元 已发¥200').includes('500'), 'stripMoneyText抹用户备注金额');
/* v1.0.10 PDF 备注栏不显示借支：只有借支备注为空，同日其他内容保留 */
const jieOnlyRows = L.dailyRows([
  { id: 'j1', projectId: p1.id, date: '2026-12-25', kind: 'jie', amount: 500, category: '生活费', createdAt: 1 },
  { id: 'j2', projectId: p1.id, date: '2026-12-25', kind: 'jie', amount: 200, category: '车费', createdAt: 2 }
], [p1], { range: ['2026-12-25', '2026-12-25'], projectId: p1.id, fillDays: true });
eq(jieOnlyRows[0].notes.length, 0, '只有借支时显示版PDF备注为空');
eq(jieOnlyRows[0].notesHidden.length, 0, '只有借支时隐藏版PDF备注为空');
eq(jieOnlyRows[0].jie, 700, '借支内部计数不受备注改动影响');
const jieMixRows = L.dailyRows([
  { id: 'm1', projectId: p1.id, date: '2026-12-25', kind: 'dian', amount: 500, workGong: 1, otHours: 0, note: '浇筑', createdAt: 1 },
  { id: 'm2', projectId: p1.id, date: '2026-12-25', kind: 'jie', amount: 500, category: '生活费', createdAt: 2 },
  { id: 'm3', projectId: p1.id, date: '2026-12-25', kind: 'liang', amount: 350, name: '砌砖', qty: 10, unit: '㎡', unitPrice: 35, createdAt: 3 },
  { id: 'm4', projectId: p1.id, date: '2026-12-25', kind: 'jiesuan', amount: 1000, category: '工资', createdAt: 4 },
  { id: 'm5', projectId: p1.id, date: '2026-12-25', kind: 'rest', amount: 0, restType: '天气不好', createdAt: 5 }
], [p1], { range: ['2026-12-25', '2026-12-25'], projectId: p1.id, fillDays: true });
eq(jieMixRows[0].notes.join('；'), '休；浇筑；工量 砌砖 10㎡×35元=¥350；结算 ¥1000（工资）',
  '同日借支段去掉，休/手写备注/工量/结算保留且分隔符干净');
eq(jieMixRows[0].notesHidden.join('；'), '休；浇筑；工量 砌砖 10㎡；结算（工资）',
  '隐藏版同日借支段去掉，其余保留且分隔符干净');
ok(!jieMixRows[0].notes.join('；').includes('生活费')
  && !jieMixRows[0].notesHidden.join('；').includes('生活费'), '两版备注均无借支分类');
const pdfSum = L.pdfSummary(decTotals);
eq(pdfSum.length, 2, 'PDF汇总只剩两项');
eq(pdfSum[0][0], '上班总个工', 'PDF汇总第一项个工');
eq(pdfSum[1][0], '加班总小时', 'PDF汇总第二项加班');
ok(!JSON.stringify(pdfSum).includes('¥'), 'PDF汇总无金额');
/* PDF 封装结构 */
const fakeJpeg = new Uint8Array([0xff, 0xd8, 0xff, 0xe0, 1, 2, 3, 0xff, 0xd9]);
const pdf = L.buildPdfFromJpegs([
  { data: fakeJpeg, width: 1240, height: 1754 },
  { data: fakeJpeg, width: 1240, height: 1754 }
]);
const pdfHead = String.fromCharCode.apply(null, pdf.subarray(0, 8));
eq(pdfHead, '%PDF-1.4', 'PDF文件头');
const pdfText = Buffer.from(pdf).toString('latin1');
ok(pdfText.includes('/Count 2'), 'PDF两页');
ok(pdfText.includes('/MediaBox [0 0 595.28 841.89]'), 'PDF A4尺寸');
ok(pdfText.trimEnd().endsWith('%%EOF'), 'PDF以EOF结尾');
ok(pdfText.includes('startxref'), 'PDF有xref');

/* v1.0.7 记工按钮组算钱：五种上班 + 三种加班 */
eq(L.workCalc(dian, { choice: 'one' }).amount, 500, '1个工=500');
eq(L.workCalc(dian, { choice: 'gong', gong: 1.5 }).amount, 750, '选工天1.5=750');
eq(L.workCalc(dian, { choice: 'hours', hours: 4 }).gong, 0.5, '选小时4折0.5工');
eq(L.workCalc(dian, { choice: 'hours', hours: 4 }).amount, 250, '选小时4=250');
eq(L.workCalc(dian, { choice: 'half', half: '上午' }).amount, 250, '上午0.5工=250');
eq(L.workCalc(dian, { choice: 'half', half: '下午' }).gong, 0.5, '下午0.5工');
eq(L.workCalc(dian, { choice: 'half', half: '全天' }).amount, 500, '全天1工=500');
const restCalc = L.workCalc(dian, { choice: 'rest', otChoice: 'hours', otHours: 3 });
eq(restCalc.amount, 0, '休息工钱0'); eq(restCalc.gong, 0, '休息个工0'); eq(restCalc.otHours, 0, '休息强制无加班');
eq(L.workCalc(dian, { choice: 'one', otChoice: 'none' }).amount, 500, '无加班=500');
eq(L.workCalc(dian, { choice: 'one', otChoice: 'gong', otGong: 0.5 }).amount, 750, '加班选工天0.5=750');
eq(L.workCalc(dian, { choice: 'one', otChoice: 'gong', otGong: 0.5 }).otHours, 3, '加班0.5工折3小时');
eq(L.workCalc(dian, { choice: 'one', otChoice: 'hours', otHours: 3 }).amount, 750, '加班选小时3=750');
eq(L.workCalc(bao, { choice: 'one', otChoice: 'gong', otGong: 1 }).amount, 520, '包工加班1工=520');
eq(L.REST_TYPES.length, 8, '8种休息类型');
ok(L.REST_TYPES.includes('天气不好') && L.REST_TYPES.includes('个人请假'), '休息类型齐全');

/* v1.0.7 休息记录：统计不计、PDF 休字不标原因 */
const restRecs = recs.concat([
  { id: 'r1', projectId: p1.id, date: '2026-12-07', kind: 'rest', restType: '天气不好', amount: 0, workGong: 0, otHours: 0 },
  { id: 'r2', projectId: p1.id, date: '2026-12-01', kind: 'rest', restType: '生病', amount: 0, workGong: 0, otHours: 0 }
]);
const decRest = L.summarize(restRecs, [p1, p2], { range: ['2026-12-01', '2026-12-31'] });
eq(decRest.wage, dec.wage, '休息不计统计工钱');
eq(decRest.dian.gong, dec.dian.gong, '休息不计个工');
eq(decRest.dian.ot, dec.dian.ot, '休息不计加班');
eq(decRest.unsettled, dec.unsettled, '休息不计未结算');
const restRows = L.dailyRows(restRecs, [p1, p2], { range: ['2026-12-01', '2026-12-31'], projectId: p1.id, fillDays: true });
const restOnly = restRows.find(r => r.date === '2026-12-07');
ok(restOnly.rest && !restOnly.hasWork, '休息日行 rest 且无上班');
eq(restOnly.gong, 0, '休息日个工0（PDF显示休）');
ok(!restOnly.notes.join('；').includes('天气不好'), 'PDF休息日备注不写原因');
ok(!restOnly.notesHidden.join('；').includes('天气不好'), '隐藏版PDF休息日备注不写原因');
const restWork = restRows.find(r => r.date === '2026-12-01');
ok(restWork.rest && restWork.hasWork && restWork.gong === 1, '同日上班+休息显示上班数字');
ok(restWork.notes[0] === '休' && !restWork.notes.join('；').includes('生病'), '同日备注只加休不写原因');
ok(restWork.notesHidden[0] === '休' && !restWork.notesHidden.join('；').includes('生病'), '隐藏版同日备注只加休');
eq(L.dailyTotals(restRows).gong, L.dailyTotals(L.dailyRows(recs, [p1, p2],
  { range: ['2026-12-01', '2026-12-31'], projectId: p1.id, fillDays: true })).gong, 'PDF合计不计休息');

/* v1.0.9 日历标记：红休 + 加班时长（隐藏金额不影响加班） */
eq(L.otLabel(3), '加班3小时', '加班文案整数');
eq(L.otLabel(2.5), '加班2.5小时', '加班文案小数');
eq(L.otLabel(2.50), '加班2.5小时', '加班文案去多余小数');
eq(L.otLabel(0), '', '无加班不显示');
const markRecs = [
  { id: 'm1', projectId: p1.id, date: '2026-12-18', kind: 'rest', restType: '正常休息', amount: 0, otHours: 0 },
  { id: 'm2', projectId: p1.id, date: '2026-12-24', kind: 'dian', amount: 750, workGong: 1, otHours: 3 },
  { id: 'm3', projectId: p1.id, date: '2026-12-24', kind: 'bao', amount: 390, workGong: 1, otHours: 2.5 },
  { id: 'm4', projectId: p2.id, date: '2026-12-24', kind: 'dian', amount: 500, workGong: 1, otHours: 6 },
  { id: 'm5', projectId: p1.id, date: '2026-12-25', kind: 'dian', amount: 500, workGong: 1, otHours: 0 },
  { id: 'm6', projectId: p1.id, date: '2026-11-24', kind: 'dian', amount: 750, workGong: 1, otHours: 3 },
  { id: 'm7', projectId: p1.id, date: '2026-12-24', kind: 'jie', amount: 500 },
  { id: 'm8', projectId: p1.id, date: '2026-12-24', kind: 'jie', amount: 200 },
  { id: 'm9', projectId: p2.id, date: '2026-12-26', kind: 'jie', amount: 300 },
  { id: 'm10', projectId: p1.id, date: '2026-12-27', kind: 'jiesuan', amount: 1000 }
];
const marksAll = L.calDayMarks(markRecs, ['2026-12-01', '2026-12-31'], null);
ok(marksAll['2026-12-18'].rest && marksAll['2026-12-18'].amt === 0, '休息日标记 rest 无金额');
eq(marksAll['2026-12-24'].ot, 11.5, '全部项目加班汇总点工+包工+他项目=11.5');
eq(marksAll['2026-12-24'].amt, 1640, '全部项目金额汇总');
eq(marksAll['2026-12-25'].ot, 0, '无加班日 ot=0 不显示');
ok(!marksAll['2026-11-24'], '范围外日期不进标记');
const marksP1 = L.calDayMarks(markRecs, ['2026-12-01', '2026-12-31'], p1.id);
eq(marksP1['2026-12-24'].ot, 5.5, '单项目加班只算该项目=5.5');
eq(L.otLabel(marksP1['2026-12-24'].ot), '加班5.5小时', '单项目加班文案');
ok(marksAll['2026-12-24'].jie, '借支日标记绿点（多笔仍一个标记）');
ok(marksAll['2026-12-26'].jie, '全部项目含他项目借支绿点');
ok(!marksP1['2026-12-26'] || !marksP1['2026-12-26'].jie, '单项目不含他项目借支绿点');
ok(marksP1['2026-12-24'].jie, '单项目含本项目借支绿点');
ok(!marksAll['2026-12-25'].jie, '无借支日无绿点');
ok(!marksAll['2026-12-27'].jie, '结算不标绿点');
const marksNoJie = L.calDayMarks(markRecs.filter(r => r.id !== 'm7' && r.id !== 'm8'),
  ['2026-12-01', '2026-12-31'], p1.id);
ok(!marksNoJie['2026-12-24'].jie, '删借支后绿点消失');

/* 主题设置 v1.0.11 */
eq(L.THEMES.length, 8, '主题共8种');
eq(new Set(L.THEMES.map(t => t.id)).size, 8, '主题id不重复');
eq(L.THEMES.map(t => t.name).join(','), '经典蓝,清新绿,活力橙,热情红,优雅紫,青碧色,玫红色,深灰黑', '主题名称清单');
eq(L.themeById('blue').primary, '#118bff', '默认经典蓝主色不变');
eq(L.themeById(undefined).id, 'blue', '旧备份无主题字段回退经典蓝');
eq(L.themeById('不存在').id, 'blue', '未知主题回退经典蓝');
for (const t of L.THEMES) {
  const v = L.themeVars(t.id);
  eq(v['--primary'], t.primary, t.name + ' 主色变量');
  eq(v['--primary-dark'], t.dark, t.name + ' 深色变量');
  ok(/^#[0-9a-f]{6}$/.test(v['--primary-soft']) && v['--primary-soft'] !== t.primary, t.name + ' 浅色tint生成');
  ok(/^\d+,\d+,\d+$/.test(v['--primary-rgb']), t.name + ' rgb三元组');
}
/* v1.0.52 取消界面风格：恢复主题设置8色，旧风格字段清除 */
eq(L.THEMES.length, 8, '主题色共8种');
eq(L.normalizeState({ projects: [], records: [], style: 'vitality', theme: 'green' }).style, undefined, '迁移清除旧风格字段');
eq(L.normalizeState({ projects: [], records: [], style: 'chinese', theme: 'green' }).theme, 'green', '迁移保留已选主题色');
eq(L.mixWhite('#000000', 1), '#ffffff', 'mixWhite全白');
eq(L.mixWhite('#118bff', 0), '#118bff', 'mixWhite零比例不变');


/* 班组总览 v1.0.16：5 工人多项目勾稽 + 今日三状态 */
const tp1 = L.makeProject('银川1', 'team', 3000);
const tp2 = L.makeProject('工地B', 'team', 4000);
const teamRecs = [
  { id: 't1', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '张师傅', amount: 750, workGong: 1, otHours: 3 },
  { id: 't2', projectId: tp1.id, date: '2026-12-30', kind: 'dian', worker: '张师傅', amount: 500, workGong: 1, otHours: 0 },
  { id: 't3', projectId: tp2.id, date: '2026-12-29', kind: 'bao', worker: '张师傅', amount: 260, workGong: 1, otHours: 0 },
  { id: 't4', projectId: tp1.id, date: '2026-12-20', kind: 'jie', worker: '张师傅', amount: 510 },
  { id: 't5', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '李师傅', amount: 500, workGong: 1, otHours: 0 },
  { id: 't6', projectId: tp1.id, date: '2026-11-30', kind: 'dian', worker: '李师傅', amount: 500, workGong: 1, otHours: 0 },
  { id: 't7', projectId: tp1.id, date: '2026-12-31', kind: 'rest', worker: '刘洋', amount: 0 },
  { id: 't8', projectId: tp1.id, date: '2026-12-15', kind: 'liang', worker: '刘洋', amount: 350 },
  { id: 't9', projectId: tp1.id, date: '2026-12-10', kind: 'jiesuan', worker: '刘洋', amount: 100 },
  { id: 't10', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '', amount: 999, workGong: 1, otHours: 0 },
  { id: 't11', projectId: tp1.id, date: '2026-12-28', kind: 'dian', worker: '王强', amount: 1000, workGong: 2, otHours: 6 },
  { id: 't12', projectId: tp1.id, date: '2026-12-31', kind: 'rest', worker: '陈亮', amount: 0 },
  { id: 't13', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '陈亮', amount: 250, workGong: 0.5, otHours: 0 }
];
const ov = L.teamOverview(teamRecs, ['张师傅', '李师傅', '王强', '刘洋', '陈亮', '张师傅'],
  ['2026-12-01', '2026-12-31'], '2026-12-31');
eq(ov.totals.count, 5, '班组5人同名合并去重');
const zw = ov.workers[0];
eq(zw.monthWage, 1510, '张师傅本月工钱跨项目=750+500+260');
eq(zw.monthGong, 3, '张师傅本月3个工'); eq(zw.monthOt, 3, '张师傅本月加班3小时');
eq(zw.unsettled, 1000, '张师傅未结算=1510-借支510');
eq(zw.projectIds.length, 2, '张师傅跨2个项目');
eq(zw.today, 'work', '张师傅今日上班');
eq(ov.workers[1].monthWage, 500, '李师傅本月只算12月');
eq(ov.workers[1].unsettled, 1000, '李师傅未结算含11月累计');
eq(ov.workers[2].today, 'none', '王强今日未记');
eq(ov.workers[3].today, 'rest', '刘洋今日休息');
eq(ov.workers[3].monthWage, 350, '刘洋工量进本月工钱');
eq(ov.workers[3].unsettled, 250, '刘洋未结算=350-结算100');
eq(ov.workers[4].today, 'work', '陈亮同日上班+休息算上班');
eq(ov.totals.monthWage, 1510 + 500 + 1000 + 350 + 250, '班组本月总工钱=各工人之和（无工人记录999不计）');
eq(ov.totals.monthGong, 3 + 1 + 2 + 0 + 0.5, '班组总个工勾稽');
eq(ov.totals.monthOt, 9, '班组总加班勾稽');
eq(ov.totals.unsettled, ov.workers.reduce((a, w) => a + w.unsettled, 0), '班组未结算=各工人之和');
const ovEmpty = L.teamOverview([], [], ['2026-12-01', '2026-12-31'], '2026-12-31');
eq(ovEmpty.totals.count, 0, '无工人总览为空'); eq(ovEmpty.totals.monthWage, 0, '无工人总工钱0');
/* 统计按工人筛选 */
const onlyZhang = L.summarize(teamRecs, [tp1, tp2], { range: ['2026-12-01', '2026-12-31'], worker: '张师傅' });
eq(onlyZhang.wage, 1510, '统计按工人张师傅工钱');
eq(onlyZhang.unsettled, 1000, '统计按工人未结算');
eq(onlyZhang.jie.amount, 510, '统计按工人借支');

/* 工人日历 v1.0.17：日历标记与 PDF 每日行只算该工人该项目 */
const wm = L.calDayMarks(teamRecs, ['2026-12-01', '2026-12-31'], tp1.id, '张师傅');
eq(wm['2026-12-31'].amt, 750, '工人日历标记只算张师傅750（不含李师傅/无工人）');
eq(wm['2026-12-31'].ot, 3, '工人日历加班标记3小时');
eq(wm['2026-12-20'].jie, true, '工人日历借支绿点');
ok(!wm['2026-12-29'], '工人日历不含其他项目记录');
const wmLi = L.calDayMarks(teamRecs, ['2026-12-01', '2026-12-31'], tp1.id, '刘洋');
eq(wmLi['2026-12-31'].rest, true, '工人日历休息标记');
eq(wmLi['2026-12-15'].amt, 350, '工人日历工量金额');
const wRows = L.dailyRows(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, worker: '张师傅', fillDays: true });
eq(wRows.length, 31, '工人PDF逐日31行');
const wTot = L.dailyTotals(wRows);
eq(wTot.wage, 1250, '工人PDF工资只含张师傅银川1=750+500');
eq(wTot.gong, 2, '工人PDF个工2'); eq(wTot.ot, 3, '工人PDF加班3');
eq(wTot.jie, 510, '工人PDF借支内部计数510');
ok(!JSON.stringify(wRows).includes('借支'), '工人PDF备注不显示借支');
ok(!JSON.stringify(wRows.map(r => r.notes)).includes('工人：'), '工人PDF备注不重复工人名');
const wRest = L.dailyRows(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, worker: '刘洋', fillDays: true });
eq(wRest.filter(r => r.date === '2026-12-31')[0].rest, true, '工人PDF休息日rest标记（红休）');
ok(!JSON.stringify(wRest).includes('结算 ¥100') === false, '工人PDF结算备注保留');

/* 批量生成员工 PDF v1.0.18：每人独立 dailyRows 只含本人，无记录也生成整月表 */
const batchWages = {};
['张师傅', '李师傅', '王强', '刘洋', '陈亮'].forEach(name => {
  const rows = L.dailyRows(teamRecs, [tp1, tp2],
    { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, worker: name, fillDays: true });
  eq(rows.length, 31, '批量PDF ' + name + ' 逐日31行');
  batchWages[name] = L.dailyTotals(rows).wage;
});
eq(batchWages['张师傅'], 1250, '批量PDF张师傅只含本人1250');
eq(batchWages['李师傅'], 500, '批量PDF李师傅只含本人500');
eq(batchWages['王强'], 1000, '批量PDF王强只含本人1000');
eq(batchWages['刘洋'], 350, '批量PDF刘洋工量350只含本人');
const noRecRows = L.dailyRows(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, worker: '赵六', fillDays: true });
eq(noRecRows.length, 31, '批量PDF无记录工人也生成整月31行');
eq(L.dailyTotals(noRecRows).wage, 0, '批量PDF无记录工人工资0不跳过');

/* v1.0.35 工人身份隔离：PDF/统计/日历只算本人（无 worker）记录，班组长主 PDF 保留工人名 */
const personalRows = L.dailyRows(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, personalOnly: true, fillDays: true });
const personal31 = personalRows.filter(r => r.date === '2026-12-31')[0];
eq(personal31.gong, 1, '工人身份PDF 12-31只算本人1个工（不含班组3.5个工）');
eq(personal31.wage, 999, '工人身份PDF 12-31只算本人工资999');
ok(!JSON.stringify(personalRows).includes('工人：'), '工人身份PDF备注不出现班组工人姓名');
eq(L.dailyTotals(personalRows).wage, 999, '工人身份PDF合计只含本人');
const leaderRows = L.dailyRows(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, fillDays: true });
ok(JSON.stringify(leaderRows).includes('工人：张师傅'), '班组长主PDF备注保留工人姓名');
const personalSum = L.summarize(teamRecs, [tp1, tp2],
  { range: ['2026-12-01', '2026-12-31'], projectId: tp1.id, personalOnly: true });
eq(personalSum.wage, 999, '工人身份统计只算本人工钱');
eq(personalSum.unsettled, 999, '工人身份统计未结算不含班组借支结算');
eq(personalSum.jie.amount, 0, '工人身份统计不含班组借支');
const personalMarks = L.calDayMarks(teamRecs, ['2026-12-01', '2026-12-31'], tp1.id, null, true);
eq(personalMarks['2026-12-31'].amt, 999, '工人身份日历标记只算本人金额');
eq(personalMarks['2026-12-31'].ot, 0, '工人身份日历不含班组加班');
ok(!personalMarks['2026-12-20'] && !personalMarks['2026-12-15'], '工人身份日历不含班组借支绿点/工量');
const personalNoteRows = L.dailyRows([
  { id: 'pn1', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '', amount: 500, workGong: 1, otHours: 0, note: '本人备注500元' },
  { id: 'pn2', projectId: tp1.id, date: '2026-12-31', kind: 'liang', worker: '', name: '贴砖', qty: 2, unit: '㎡', unitPrice: 50, amount: 100 },
  { id: 'pn3', projectId: tp1.id, date: '2026-12-31', kind: 'jiesuan', worker: '', amount: 200 },
  { id: 'pn4', projectId: tp1.id, date: '2026-12-31', kind: 'dian', worker: '6', amount: 500, workGong: 1, otHours: 0, note: '班组备注' }
], [tp1], { range: ['2026-12-31', '2026-12-31'], personalOnly: true, fillDays: true });
ok(personalNoteRows[0].notes.join('；').includes('本人备注'), '工人身份PDF保留本人备注');
ok(personalNoteRows[0].notes.join('；').includes('工量 贴砖'), '工人身份PDF保留工量备注');
ok(personalNoteRows[0].notes.join('；').includes('结算'), '工人身份PDF保留结算备注');
ok(!JSON.stringify(personalNoteRows).includes('工人：6') && !JSON.stringify(personalNoteRows).includes('班组备注'),
  '工人身份PDF不泄漏班组姓名与备注');
ok(!personalNoteRows[0].notesHidden.join('；').includes('500'), '工人身份隐藏版备注仍抹金额');
/* v1.0.35 PDF无加班横杠 */
eq(L.pdfOtText({ ot: 0 }), '—', 'PDF上班无加班显示中长横杠不显示0');
eq(L.pdfOtText({ ot: 3 }), '3', 'PDF有加班显示小时数');
eq(L.pdfOtText({ ot: 1.5 }), '1.5', 'PDF加班小数显示');
eq(L.pdfOtText({}), '—', 'PDF无记录加班横杠');
eq(L.dailyTotals([{ gong: 1, ot: 0, wage: 500 }, { gong: 1, ot: 3, wage: 750 }]).ot, 3, 'PDF合计加班不变');


/* GitHub 更新检查 v1.0.21 */
eq(L.compareVersion('1.0.21', '1.0.20'), 1, '版本比较新版大');
eq(L.compareVersion('v1.0.20', '1.0.21'), -1, '版本比较旧版小');
eq(L.compareVersion('1.0.21', 'v1.0.21'), 0, '版本比较相等');
eq(L.compareVersion('1.1.0', '1.0.99'), 1, '版本比较次版本');
const rel = { tag_name: 'v1.0.24', body: '【新增】测试日志', html_url: 'https://github.com/huaxi6/project-jigong/releases/tag/v1.0.24',
  assets: [{ name: 'project-jigong-v1.0.24.apk', browser_download_url: 'https://x/apk' },
           { name: 'project-jigong-v1.0.24.ipa', browser_download_url: 'https://x/ipa' }] };
eq(L.parseGithubRelease(rel, 'android').downloadUrl, 'https://x/apk', '安卓选APK资产');
eq(L.parseGithubRelease(rel, 'ios').downloadUrl, 'https://x/ipa', 'iOS选IPA资产');
eq(L.parseGithubRelease(rel, 'android').version, '1.0.24', 'Release版本解析去v');
ok(L.shouldPromptUpdate('1.0.23', L.parseGithubRelease(rel, 'android'), null, '2026-12-31'), '有新版应弹窗');
ok(!L.shouldPromptUpdate('1.0.24', L.parseGithubRelease(rel, 'android'), null, '2026-12-31'), '同版不弹窗');
ok(!L.shouldPromptUpdate('1.0.21', L.parseGithubRelease(rel, 'android'),
  { version: '1.0.24', date: '2026-12-31' }, '2026-12-31'), '点稍后当天不重复弹');
ok(L.shouldPromptUpdate('1.0.22', L.parseGithubRelease(rel, 'android'),
  { version: '1.0.24', date: '2026-12-30' }, '2026-12-31'), '稍后次日再弹');
eq(L.parseGithubRelease({ tag_name: 'nightly' }, 'android'), null, '非版本tag忽略');

/* v1.0.23 全新安装预置项目名 + 老数据不改名 */
eq(L.DEFAULT_PROJECT_NAME, '未命名', '全新安装预置项目名为未命名');
eq(L.APP_VERSION, '1.0.58', '版本号1.0.58');
const oldState = { role: 'leader', projects: [
    { id: 'a', name: '银川1', type: 'team', workers: ['张师傅'] },
    { id: 'b', name: '银川1', type: 'personal', workers: [] }],
  records: [{ id: 'r1', projectId: 'a', date: '2026-12-31', kind: 'dian', amount: 500 }] };
const migrated = L.normalizeState(JSON.parse(JSON.stringify(oldState)));
eq(migrated.projects[0].name, '银川1', '老数据班组项目名不改');
eq(migrated.projects[1].name, '银川1', '老数据工人项目名不改');
eq(migrated.records.length, 1, '老数据记录保留');
eq(migrated.records[0].amount, 500, '老数据记录金额不动');
ok(L.shouldPromptUpdate('1.0.23', L.parseGithubRelease(
  { tag_name: 'v1.0.24', assets: rel.assets }, 'android'), null, '2026-12-31'),
  'v1.0.23收到v1.0.24弹窗');
ok(L.shouldPromptUpdate('1.0.24', L.parseGithubRelease(
  { tag_name: 'v1.0.25', assets: rel.assets }, 'ios'), null, '2027-01-01'),
  'v1.0.24收到v1.0.25弹窗');

/* v1.0.23 自定义备份位置：文件 URI 优先、旧文件夹兼容、默认下载 */
const bkFile = L.normalizeState({ projects: [], records: [], backupFileUri: 'content://doc/1', backupFileName: '记工自动备份.json', backupDirUri: 'content://tree/old', backupDirName: '旧文件夹' });
eq(bkFile.backupFileUri, 'content://doc/1', '备份文件URI保留');
eq(L.backupPlaceLabelFor(bkFile), '记工自动备份.json', '文件位置标签优先于旧文件夹');
eq(L.backupPlaceLabelFor({ backupDirUri: 'content://tree/old', backupDirName: '旧文件夹' }), '旧文件夹 / 记工自动备份.json', '旧文件夹位置兼容标签');
eq(L.backupPlaceLabelFor({}), '下载文件夹 / 记工自动备份.json', '默认下载文件夹标签');
const bkOld = L.normalizeState({ projects: [], records: [], backupDirUri: 'content://tree/old' });
eq(bkOld.backupFileUri, '', '老数据补空备份文件URI');
eq(bkOld.backupDirUri, 'content://tree/old', '老数据文件夹URI不丢');

/* v1.0.24 任意文件夹路径优先于文件/旧文件夹 */
const bkPath = L.normalizeState({ projects: [], records: [], backupDirPath: '/storage/emulated/0/Tencent/记工', backupFileUri: 'content://doc/1' });
eq(bkPath.backupDirPath, '/storage/emulated/0/Tencent/记工', '任意路径保留');
eq(L.backupPlaceLabelFor(bkPath), '/storage/emulated/0/Tencent/记工/记工自动备份.json', '任意路径标签优先');
eq(L.normalizeState({ projects: [], records: [] }).backupDirPath, '', '老数据补空任意路径');

/* v1.0.25 iOS：文件位置显示带父文件夹，文件夹位置标签不变 */
eq(L.backupPlaceLabelFor({ backupFileUri: 'b64file', backupFileName: '记工备份 / 记工自动备份.json' }),
  '记工备份 / 记工自动备份.json', 'iOS文件位置显示父文件夹');
eq(L.backupPlaceLabelFor({ backupFileUri: 'b64file', backupFileName: '记工备份 / 记工自动备份 2.json' }),
  '记工备份 / 记工自动备份 2.json', '冲突生成2号文件如实显示');
eq(L.backupPlaceLabelFor({ backupDirUri: 'b64dir', backupDirName: '记工备份' }),
  '记工备份 / 记工自动备份.json', 'iOS文件夹位置标签');
/* v1.0.26 iOS 失效原因透传 + 更新弹窗 */
ok(L.shouldPromptUpdate('1.0.25', L.parseGithubRelease(
  { tag_name: 'v1.0.26', assets: rel.assets }, 'ios'), null, '2027-01-01'),
  'v1.0.25收到v1.0.26弹窗');
eq(L.backupFailHint('系统拒绝访问所选位置'), '自定义位置失效：系统拒绝访问所选位置，请点「备份位置」重新选择备份文件夹', '失效提示带真实原因');
eq(L.backupFailHint(''), '自定义位置失效，请点「备份位置」重新选择备份文件夹', '无原因时仍引导重选');
eq(L.backupFailHint(null), '自定义位置失效，请点「备份位置」重新选择备份文件夹', '空原因不崩');
/* v1.0.28 iOS 删除自定义备份位置：清旧位置，安卓保留 */
const bkIosOld = { backupDirUri: 'b64dir', backupDirName: '记工备份', backupFileUri: 'b64file', backupFileName: '记工备份 / 记工自动备份.json', backupDirPath: '/x' };
eq(L.clearCustomBackupForIos(bkIosOld, true), true, 'iOS旧自定义位置被清理');
eq(bkIosOld.backupDirUri + bkIosOld.backupFileUri + bkIosOld.backupDirPath, '', 'iOS清理后无自定义位置残留');
eq(L.clearCustomBackupForIos(bkIosOld, true), false, 'iOS无自定义位置时不误报清理');
const bkAndroidKeep = { backupDirPath: '/storage/emulated/0/Tencent/记工', backupFileUri: 'content://doc/1' };
eq(L.clearCustomBackupForIos(bkAndroidKeep, false), false, '安卓不清自定义位置');
eq(bkAndroidKeep.backupDirPath, '/storage/emulated/0/Tencent/记工', '安卓任意位置保留');
eq(L.APP_VERSION, '1.0.58', '版本号1.0.58');
eq(L.fmtBytes(153213), '150 KB', '下载大小格式化KB');
eq(L.fmtBytes(1048576), '1 MB', '下载大小格式化MB');
eq(L.parseGithubRelease({ tag_name: 'v1.0.26', assets: [{ name: 'a.apk', browser_download_url: 'https://x/a', size: 153213 }] }, 'android').size, 153213, '更新资产带大小');
eq(L.parseChangelogItems('【新增】甲\n【修复】乙\n普通一行').map(i=>i.cls).join(','), 'add,fix,other', '日志标签解析');
eq(L.parseChangelogHistory('v1.0.26（2027-01-01）\n【优化】抽屉\n\nv1.0.25（2027-01-01）\n【修复】失效').length, 2, '历史日志分组');

/* v1.0.30 深色模式：外观三档解析 + 深色主题变量 + 旧数据默认跟随系统 */
eq(L.appearanceById('dark').name, '深色', '外观深色');
eq(L.appearanceById('light').name, '浅色', '外观浅色');
eq(L.appearanceById(undefined).id, 'system', '旧备份无外观默认跟随系统');
eq(L.appearanceById('bogus').id, 'system', '未知外观回退跟随系统');
eq(L.resolveAppearance('system', true), 'dark', '跟随系统+系统深色=深色');
eq(L.resolveAppearance('system', false), 'light', '跟随系统+系统浅色=浅色');
eq(L.resolveAppearance('dark', false), 'dark', '强制深色不随系统');
eq(L.resolveAppearance('light', true), 'light', '强制浅色不随系统');
const darkVars = L.themeVars('blue', true);
ok(darkVars['--primary-soft'] !== L.themeVars('blue', false)['--primary-soft'], '深色soft为深tint非浅色块');
eq(darkVars['--primary'], '#118bff', '深色经典蓝主色不变');
eq(L.themeVars('black', true)['--primary'], '#8a939e', '深灰黑深色下提亮');
L.THEMES.forEach(t => ok(L.themeVars(t.id, true)['--primary-soft'].startsWith('#'), '深色主题变量齐全 ' + t.id));
const normOld = L.normalizeState({ projects: [], records: [] });
eq(normOld.appearance, 'system', '旧数据迁移补外观跟随系统');
const normDark = L.normalizeState({ projects: [], records: [], appearance: 'dark' });
eq(normDark.appearance, 'dark', '备份导入保留深色设置');


eq(L.normalizeState({ projects: [], records: [] }).splashEnabled, true, '启动动画默认开启');
eq(L.normalizeState({ projects: [], records: [], splashEnabled: false }).splashEnabled, false, '备份导入保留启动动画关闭');


/* v1.0.31 备份设置入口副文案 */
eq(L.backupEntrySubText({}), '尚未自动备份', '入口未备份文案');
eq(L.backupEntrySubText({ lastAutoBackupAt: new Date(2027,0,1,2,26).getTime(), lastAutoBackupOk: true }),
  '上次自动备份 1月1日 02:26', '入口显示上次自动备份时间');
eq(L.backupEntrySubText({ lastAutoBackupAt: new Date(2027,0,1,2,26).getTime(), lastAutoBackupOk: false }),
  '上次自动备份失败 1月1日 02:26', '入口显示失败');


/* v1.0.58 双系统返回动画 + 批量生成文档（安卓功能同步苹果） */
{
  const fs = require('fs'), path = require('path'), root = path.join(__dirname, '..');
  const app = fs.readFileSync(path.join(root, 'www/app.js'), 'utf8');
  const html = fs.readFileSync(path.join(root, 'www/index.html'), 'utf8');
  const main = fs.readFileSync(path.join(root, 'android/src/com/xingchen/jigong/MainActivity.java'), 'utf8');
  ok(app.includes('function backAnimEnabled()')
    && !/function backAnimEnabled\(\) \{[^}]*isIosApp/.test(app),
    '返回动画双系统启用无iOS门控');
  ok(app.includes("'back-anim'") && app.includes('ev.clientX > 26'),
    '左边缘26px跟手侧滑');
  ok(app.includes('makeBackUnderlay') && app.includes('spawnBackExitClone')
    && app.includes('setUnderlayParallax'), '上一页下层露出+出场克隆滑出+视差');
  ok(app.includes('d.dx > threshold') && app.includes('vel > 0.45'),
    '松手阈值/快速滑动判定返回，未达弹回');
  ok(html.includes('#back-underlay') && html.includes('.back-exit-clone')
    && html.includes('body.back-anim #overlay'), '返回动画样式双系统类触发');
  ok(app.includes("function batchDocLabel() { return '批量生成文档'; }")
    && !app.includes("isIosApp() ? '批量生成 PDF'"),
    '双系统批量生成文档无iOS门控');
  ok(app.includes('function openBatchDocFormat()') && app.includes('function buildBatchExcelFile('),
    '批量先选格式+批量Excel单份生成');
  ok(app.includes('shareExcelFiles(files)') && app.includes("replace(/\\.pdf$/i, '.xlsx')"),
    '批量Excel一人一份多文件分享、文件名换xlsx');
  ok(app.includes('showWage: false /* 默认隐藏工资'), '批量文档默认隐藏工资');
  ok(app.includes('v1.0.58（2027-01-02）') && app.includes('双系统生成文档')
    && main.includes('v1.0.58（2027-01-02）') && main.includes('双系统生成文档'),
    '更新日志www+安卓原生写明双系统生成文档/批量/返回动画');
  const iosVc = fs.readFileSync(path.join(root, 'ios/ProjectJigong/ViewController.swift'), 'utf8');
  ok(iosVc.includes('shareExcel') && iosVc.includes('shareExcels')
    && iosVc.includes('UTType(filenameExtension: "xlsx")')
    && iosVc.includes('org.openxmlformats.spreadsheetml.sheet'),
    'iOS原生Excel桥单/多文件+UTType');
  ok(iosVc.includes('allowsBackForwardNavigationGestures = false'),
    'iOS关闭原生前进后退手势由页内跟手接管');
  ok(iosVc.includes('生成失败') && iosVc.includes('__nativeToast'),
    'iOS文档生成失败明确提示');
  console.log(`v1.0.58 双系统返回动画+批量文档断言通过，累计 ${n} 条`);
}
console.log(`逻辑测试全部通过：${n} 条断言`);

/* v1.0.32 分享 PDF 选月份：快捷/跨年/标签/文件名 */
const jan1 = new Date(2027, 0, 1);
eq(L.quickMonthKeys('month', jan1, 2027).join(','), '2027-1', '快捷本月');
eq(L.quickMonthKeys('3', jan1, 2027).join(','), '2026-11,2026-12,2027-1', '近3月跨年');
eq(L.quickMonthKeys('6', jan1, 2027).join(','), '2026-8,2026-9,2026-10,2026-11,2026-12,2027-1', '近6月跨年');
eq(L.quickMonthKeys('year', jan1, 2027).join(','), '2027-1', '全年不含未来月');
eq(L.quickMonthKeys('year', jan1, 2026).length, 12, '往年全年12月');
eq(L.shiftMonthKey('2026-12', 1), '2027-1', '月份加一跨年');
eq(L.shiftMonthKey('2027-1', -1), '2026-12', '月份减一跨年');
eq(L.monthsLabel(['2027-1', '2026-11', '2026-12']), '2026年11月 -- 2027年1月', '连续月份标签双小横杠范围');
eq(L.monthsLabel(['2026-10', '2026-12']), '2026年10月、12月', '不连续月份标签逐个列');
eq(L.monthsFilenamePart(['2026-12']), '2026年12月', '单月文件名');
eq(L.monthsFilenamePart(['2026-11', '2026-12', '2027-1']), '2026年11月 -- 2027年1月', '连续多月文件名双小横杠范围');
eq(L.monthsFilenamePart(['2026-10', '2026-12']), '2026年10月、2026年12月', '不连续月份文件名逐个列');
console.log(`v1.0.32 月份逻辑断言通过，累计 ${n} 条`);

/* v1.0.39 用户须知首次同意判定 */
eq(L.shouldShowNotice(false, false), true, '全新安装未同意弹须知');
eq(L.shouldShowNotice(false, true), false, '已同意不弹');
eq(L.shouldShowNotice(true, false), false, '已有数据老用户不弹');
eq(L.shouldShowNotice(true, true), false, '老用户已同意不弹');
console.log(`v1.0.39 须知判定断言通过，累计 ${n} 条`);

/* v1.0.42 记工公式加班×总金额 */
const fDian = L.defaultStd('dian'); /* 500元/工, 加班6小时折1工 */
eq(L.workFormulaText(fDian, L.workCalc(fDian, { choice: 'one', otChoice: 'hours', otHours: 2 }), 'hours'),
  '1 个工 × 500 元，加班 2 小时 × 166.67 元', '点工加班2小时公式带加班总金额');
eq(L.workCalc(fDian, { choice: 'one', otChoice: 'hours', otHours: 2 }).amount, 666.67, '点工1工+加班2小时=666.67');
eq(L.workFormulaText(fDian, L.workCalc(fDian, { choice: 'one', otChoice: 'hours', otHours: 3 }), 'hours'),
  '1 个工 × 500 元，加班 3 小时 × 250 元', '点工加班3小时公式带加班总金额');
eq(L.workFormulaText(fDian, L.workCalc(fDian, { choice: 'gong', gong: 1.5, otChoice: 'gong', otGong: 0.5 }), 'gong'),
  '1.5 个工 × 500 元，加班 0.5 个工 × 250 元', '加班选工天公式带加班总金额');
const fBao = L.defaultStd('bao'); /* 260元/工, 加班6小时折1工 */
eq(L.workFormulaText(fBao, L.workCalc(fBao, { choice: 'hours', hours: 8, otChoice: 'hours', otHours: 3 }), 'hours'),
  '1 个工 × 260 元，加班 3 小时 × 130 元', '包工加班公式带加班总金额');
const fHour = Object.assign({}, fDian, { otMode: 'hour', otHourPrice: 100 });
eq(L.workFormulaText(fHour, L.workCalc(fHour, { choice: 'one', otChoice: 'hours', otHours: 2 }), 'hours'),
  '1 个工 × 500 元，加班 2 小时 × 200 元', '按小时计价公式带加班总金额');
eq(L.workFormulaText(fDian, L.workCalc(fDian, { choice: 'one', otChoice: 'none' }), 'none'),
  '1 个工 × 500 元', '无加班公式不变');
console.log(`v1.0.42 公式断言通过，累计 ${n} 条`);

/* v1.0.43 更新日志只显示当前版本 */
const clHist = 'v1.0.43（2027-01-01）\n【优化】只显示当前\n\nv1.0.42（2027-01-01）\n【优化】旧版\n\nv1.0.0（2026-12-31）\n【新增】首版';
eq(L.currentChangelogGroups(clHist, '1.0.43').length, 1, '日志只留当前版一组');
eq(L.currentChangelogGroups(clHist, '1.0.43')[0].version, '1.0.43', '日志当前版为1.0.43');
eq(L.currentChangelogGroups(clHist, '1.0.42')[0].version, '1.0.42', '日志按当前版本号过滤');
eq(L.currentChangelogGroups(clHist, '9.9.9').length, 1, '日志找不到当前版也只留一组不带旧版');
console.log(`v1.0.43 日志断言通过，累计 ${n} 条`);

/* v1.0.43 未来日期拦截判定 */
eq(L.isFutureDate('2027-01-02', '2027-01-01'), true, '明天是未来日期');
eq(L.isFutureDate('2027-01-01', '2027-01-01'), false, '今天不拦');
eq(L.isFutureDate('2026-12-31', '2027-01-01'), false, '过去不拦');
eq(L.isFutureDate('2027-02-01', '2027-01-31'), true, '跨月未来拦');
console.log(`v1.0.43 未来日期断言通过，累计 ${n} 条`);
/* v1.0.49 iOS农历中文数字解析 */
eq(L.parseLunarDayText('廿四'), 24, 'iOS农历廿四解析24');
eq(L.parseLunarDayText('初一'), 1, 'iOS农历初一解析1');
eq(L.parseLunarDayText('三十'), 30, 'iOS农历三十解析30');
eq(L.parseLunarDayText('24'), 24, '安卓农历数字串解析24');
eq(L.parseLunarDayText('二十四日'), 24, '农历二十四日解析24');
console.log(`v1.0.49 农历断言通过，累计 ${n} 条`);

/* v1.0.55 取消启动修复回退 v1.0.52 启动状态（原生资源断言） */
{
  const fs = require('fs'), path = require('path'), root = path.join(__dirname, '..');
  const styles = fs.readFileSync(path.join(root, 'android/res/values/styles.xml'), 'utf8');
  const main = fs.readFileSync(path.join(root, 'android/src/com/xingchen/jigong/MainActivity.java'), 'utf8');
  ok(styles.includes('#F5F6F8') && styles.includes('#FFFFFF') && !styles.includes('splash_background'), '启动主题回退v1.0.52浅色');
  ok(!fs.existsSync(path.join(root, 'android/res/values-v31/styles.xml')), '无Android12+启动屏覆盖');
  ok(!fs.existsSync(path.join(root, 'android/res/drawable/splash_background.xml')), '无夜空启动底资源');
  ok(!fs.existsSync(path.join(root, 'android/res/drawable-nodpi/splash_icon.png')), '无夜空启动图标资源');
  ok(main.includes('setBackgroundDrawableResource(android.R.color.transparent)'), '窗口透明回退v1.0.52');
  ok(main.includes('wv.setBackgroundColor(BG_COLOR)'), 'WebView加载期浅色底回退');
  ok(!main.includes('NativeSplashView') && !main.includes('SPLASH_BG'), '无原生夜空启动层');
  console.log(`v1.0.55 启动回退断言通过，累计 ${n} 条`);
}

/* v1.0.58 双系统生成文档 + Excel 导出（方案二清爽蓝） */
{
  const fs = require('fs'), path = require('path'), root = path.join(__dirname, '..');
  const xp = L.makeProject('银川1', 'personal', 3000);
  const xrecs = [
    { projectId: xp.id, date: '2027-01-01', kind: 'dian', amount: 500, workGong: 1, otHours: 0, note: '正常上班' },
    { projectId: xp.id, date: '2027-01-02', kind: 'dian', amount: 666.67, workGong: 1, otHours: 2, note: '加班赶工' },
    { projectId: xp.id, date: '2027-01-03', kind: 'rest', amount: 0, note: '天气不好' },
    { projectId: xp.id, date: '2027-01-04', kind: 'jie', amount: 300, category: '生活费', note: '预支' },
    { projectId: xp.id, date: '2027-01-05', kind: 'dian', amount: 750, workGong: 1, otHours: 3, note: '工资750元' },
    { projectId: xp.id, date: '2027-01-06', kind: 'dian', amount: 500, workGong: 1, otHours: 0, worker: '张师傅' }
  ];
  function xsec(y, m, show, personalOnly) {
    const rows = L.dailyRows(xrecs, [xp], { range: L.monthRange(y, m), projectId: xp.id, personalOnly: !!personalOnly, fillDays: true });
    if (!show) rows.forEach(r => { r.notes = r.notesHidden; });
    return { title: y + '年' + m + '月', rows, totals: L.dailyTotals(rows) };
  }
  function unzipStored(buf) {
    const out = {}; let off = 0;
    while (off + 30 <= buf.length && buf.readUInt32LE(off) === 0x04034b50) {
      const size = buf.readUInt32LE(off + 18), nlen = buf.readUInt16LE(off + 26), elen = buf.readUInt16LE(off + 28);
      const name = buf.toString('utf8', off + 30, off + 30 + nlen);
      out[name] = buf.toString('utf8', off + 30 + nlen + elen, off + 30 + nlen + elen + size);
      off += 30 + nlen + elen + size;
    }
    return out;
  }
  /* 显示工资单月：工人身份只算本人（张师傅记录不入表） */
  const showBytes = Buffer.from(L.buildXlsxWorkbook({
    projLab: '银川1', subtitle: '项目：银川1 · 月份：2027年1月', rangeLabel: '2027年1月',
    showWage: true, showProject: false, sections: [xsec(2027, 1, true, true)] }));
  eq(showBytes.subarray(0, 2).toString(), 'PK', 'Excel文件头PK真xlsx');
  const showParts = unzipStored(showBytes);
  ok(showParts['xl/workbook.xml'].includes('2027年1月') && !showParts['xl/workbook.xml'].includes('总计'), '单月一个工作表无总计表');
  ok(showParts['xl/styles.xml'].includes('FF1B6EF3') && showParts['xl/styles.xml'].includes('FFF2F7FE'), '方案二蓝表头+浅蓝交替行样式');
  const s1 = showParts['xl/worksheets/sheet1.xml'];
  ok(s1.includes('金额（元）') && s1.includes('本月工资') && s1.includes('未结算'), '显示版有金额列与工资汇总');
  ok(s1.includes('<f>SUM(D8:D38)</f>') && s1.includes('<f>SUM(F8:F38)</f>'), '合计行个工/金额SUM公式');
  ok(s1.includes('<v>666.67</v>') && s1.includes('<v>500</v>'), '金额数值单元格');
  ok(s1.includes('>休<') && /s="1[56]"[^>]*><is><t[^>]*>休</.test(s1), '休息红休单元格');
  ok(s1.includes('>—<'), '无加班中长横杠');
  ok(!s1.includes('借支') && !s1.includes('生活费') && !s1.includes('天气不好'), '备注不显示借支/分类与休息原因');
  ok(!s1.includes('张师傅'), '工人身份Excel不出现班组员工姓名');
  ok(s1.includes('ySplit="7"') && s1.includes('autoFilter') && s1.includes('orientation="landscape"'), '冻结表头+筛选+横向打印');
  /* 隐藏工资多月：每月一表+总计表，无任何金额 */
  const hideBytes = Buffer.from(L.buildXlsxWorkbook({
    projLab: '银川1', subtitle: '项目：银川1', rangeLabel: '2026年12月 -- 2027年1月',
    showWage: false, showProject: false, sections: [xsec(2026, 12, false, true), xsec(2027, 1, false, true)] }));
  const hideParts = unzipStored(hideBytes);
  ok(hideParts['xl/workbook.xml'].includes('2026年12月') && hideParts['xl/workbook.xml'].includes('2027年1月')
    && hideParts['xl/workbook.xml'].includes('总计'), '多月每月一表加总计表');
  const hideAll = Object.values(hideParts).join('');
  ok(!hideAll.includes('金额（元）') && !hideAll.includes('本月工资') && !hideAll.includes('未结算')
    && !hideAll.includes('¥') && !hideAll.includes('666.67') && !hideAll.includes('750元'), '隐藏版无金额列/汇总/备注金额');
  ok(hideParts['xl/worksheets/sheet3.xml'].includes('&apos;2027年1月&apos;!'), '总计表公式引用各月表');
  ok(!hideAll.includes('张师傅') && !hideAll.includes('借支'), '隐藏版工人隔离+无借支');
  /* 班组长口径保留工人姓名 */
  const leaderParts = unzipStored(Buffer.from(L.buildXlsxWorkbook({
    projLab: '银川1', subtitle: '项目：银川1', rangeLabel: '2027年1月',
    showWage: true, showProject: false, sections: [xsec(2027, 1, true, false)] })));
  ok(leaderParts['xl/worksheets/sheet1.xml'].includes('张师傅'), '班组长Excel保留工人姓名');
  eq(L.xlsxSheetName('a/b:c', {}), 'abc', '工作表名去非法字符');
  /* 入口门控与原生桥源码断言 */
  const app = fs.readFileSync(path.join(root, 'www/app.js'), 'utf8');
  const main = fs.readFileSync(path.join(root, 'android/src/com/xingchen/jigong/MainActivity.java'), 'utf8');
  const provider = fs.readFileSync(path.join(root, 'android/src/com/xingchen/jigong/ApkProvider.java'), 'utf8');
  const manifest = fs.readFileSync(path.join(root, 'android/AndroidManifest.xml'), 'utf8');
  const iosPlist = fs.readFileSync(path.join(root, 'ios/ProjectJigong/Info.plist'), 'utf8');
  ok(app.includes("function shareBtnLabel() { return '生成文档'; }")
    && !app.includes("isIosApp() ? '导出 PDF'"), '双系统生成文档无iOS门控');
  ok(app.includes('生成 PDF 格式') && app.includes('生成 Excel 格式'), '格式二级页两格式');
  ok(app.includes('批量生成文档') && app.includes('bpdf-format'), '双系统批量生成文档可选格式');
  ok(main.includes('shareExcel') && main.includes('spreadsheetml.sheet'), '安卓原生Excel分享桥xlsx MIME');
  ok(provider.includes('"excel"') && provider.includes('spreadsheetml.sheet'), 'Provider Excel类型');
  ok(manifest.includes('versionCode="59"') && manifest.includes('versionName="1.0.58"'), '安卓版本1.0.58/59');
  ok(iosPlist.includes('<string>1.0.58</string>') && iosPlist.includes('<string>59</string>'), 'iOS版本1.0.58 build59');
  const pbx = fs.readFileSync(path.join(root, 'ios/ProjectJigong.xcodeproj/project.pbxproj'), 'utf8');
  ok(pbx.includes('MARKETING_VERSION = 1.0.58;') && pbx.includes('CURRENT_PROJECT_VERSION = 59;')
    && pbx.includes('PRODUCT_BUNDLE_IDENTIFIER = com.xingchen.jigong;'), 'iOS工程版本/bundle id');
  console.log(`v1.0.58 Excel断言通过，累计 ${n} 条`);
}
console.log(`逻辑测试全部通过：${n} 条断言`);
