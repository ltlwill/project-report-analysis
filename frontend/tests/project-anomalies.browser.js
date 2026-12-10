import { readFile } from 'node:fs/promises';
import * as XLSX from 'xlsx';

export default async function testProjectAnomalies(page, onPreview = async () => {}) {
  const context = await page.context().browser().newContext({ viewport: { width: 1440, height: 1000 } });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: 'http://localhost:5173' });
  const app = await context.newPage();
  const errors = [];
  const requests = [];
  app.on('pageerror', error => errors.push(error.message));
  const check = (ok, message) => { if (!ok) throw new Error(message); };
  const person = {
    empNo: 'TEST001', name: '测试甲', empType: 'IDL', attName: '测试甲', salType: '月薪',
    hire: '2026-01-01', leave: null, status: '在职', expected: 1, filled: 1,
    missing: 0, mismatch: 1, expHours: 8, repHours: 7, extra: 0, maxStreak: 0, lastMiss: null,
  };
  const projectPeople = [
    { empNo: 'TEST001', name: '测试甲', empType: 'IDL', salType: '月薪', status: '在职', hire: '2026-01-01', leave: null, missingProjects: 1, dateMismatchProjects: 3 },
    { empNo: 'TEST002', name: '无考勤测试乙', empType: 'DL', salType: '时薪', status: '已离职', hire: '2026-01-01', leave: '2026-12-05', missingProjects: 2, dateMismatchProjects: 0 },
    { empNo: 'TEST003', name: '未匹配测试丙', empType: '', salType: '月薪', status: '未匹配', hire: null, leave: null, missingProjects: 0, dateMismatchProjects: 1 },
  ];
  const detail = (empNo, reportId, projectCode, reason, startDate, endDate, reportDate = '2026-12-03') => ({
    empNo, reportId, reportDate, projectCode, projectName: projectCode === 'GONE' ? '报告保存的项目名称' : `测试项目${projectCode}`,
    startDate, endDate, kind: reason === '项目不存在' ? '项目不存在' : '项目日期不匹配', reason,
  });
  const overview = {
    meta: {
      generatedAt: '2026-12-07T00:00:00Z', dateStart: '2026-12-01', dateEnd: '2026-12-31', totalDates: 1,
      months: ['2026-11', '2026-12'], persons: 1, expected: 1, filled: 1,
      stats: { rosterPersons: 3, hrRows: 2, transferApplied: 0, badTransfer: 0, noHrMatch: 1, outsideRangeDays: 0,
        leftPersons: 0, monthlyPersons: 1, hourlyPersons: 0, monthly: { expected: 1, filled: 1 },
        hourly: { expected: 0, filled: 0 }, mismatch: 1, monthlyRestDays: 0, holidayDays: 0 },
    },
    dates: ['2026-12-03'], persons: [person],
    personDays: [{ empNo: 'TEST001', date: '2026-12-03', workType: '工作日', hours: 8, reported: 1, reportHours: 7, salType: '月薪', reportCount: 1, mismatch: 1 }],
    extraDays: [], neverReporter: [], projectAnomalyPersons: projectPeople,
    projectAnomalies: [
      detail('TEST001', '90071992547409931', 'GONE', '项目不存在', null, null),
      detail('TEST001', '90071992547409931', 'NO_START', '开始日期缺失', null, null),
      detail('TEST001', '90071992547409931', 'FUTURE', '填报日期早于项目开始日期', '2026-12-04', null),
      detail('TEST001', '90071992547409931', 'ENDED', '填报日期晚于项目结束日期', '2026-11-01', '2026-12-02'),
      detail('TEST002', 'R2', 'GONE', '项目不存在', null, null),
      detail('TEST002', 'R3', 'GONE', '项目不存在', null, null, '2026-12-04'),
      detail('TEST003', 'R4', 'LONG-CODE-'.repeat(8), '开始日期缺失', null, null),
    ],
  };
  overview.projectAnomalies[6].projectName = '这是用于检查超长项目名称换行且不会撑出横向滚动条的测试项目名称'.repeat(3);
  const empty = { ...overview, dates: [], persons: [], personDays: [], projectAnomalyPersons: [], projectAnomalies: [] };
  const projectOnly = { ...overview, persons: [], personDays: [], extraDays: [], neverReporter: [] };
  const blankFields = {
    ...overview,
    projectAnomalies: overview.projectAnomalies.map(row => row.empNo === 'TEST002'
      ? { ...row, projectCode: row.reportId === 'R2' ? null : '  ', projectName: '' } : row),
  };
  const batch = {
    ...overview,
    projectAnomalyPersons: [...projectPeople, { empNo: 'TEST004', name: '无考勤在职丁', empType: 'IDL', salType: '月薪', status: '在职', hire: '2026-01-01', leave: null, missingProjects: 1, dateMismatchProjects: 1 }],
    projectAnomalies: [...overview.projectAnomalies,
      detail('TEST004', 'R6', 'FUTURE', '填报日期早于项目开始日期', '2026-12-05', null, '2026-12-04'),
      detail('TEST004', 'R5', 'GONE', '项目不存在', null, null, '2026-12-02'),
    ],
  };
  const notifications = [];
  let notifyReceived;
  const firstNotification = new Promise(resolve => { notifyReceived = resolve; });
  let permission = false;
  let notifyFailure = false;
  let notifyGate = Promise.resolve();
  let releaseNotify = () => {};
  let mode = 'loaded';
  let release;
  const gate = new Promise(resolve => { release = resolve; });
  await context.addInitScript(() => {
    localStorage.setItem('wh_token', 'isolated-ui-test');
    localStorage.setItem('wh_user', JSON.stringify({ empNo: 'TEST', name: '测试账号' }));
  });
  await app.route('http://localhost:5173/api/**', async route => {
    const url = new URL(route.request().url());
    let data;
    if (url.pathname.endsWith('/analysis/overview')) {
      requests.push(url.search);
      if (mode === 'loading') await gate;
      if (mode === 'error') return route.fulfill({ status: 500, json: { code: 500, msg: '分析数据加载失败', data: null } });
      data = mode === 'empty' ? empty : mode === 'batch' ? batch : mode === 'blank' ? blankFields
        : mode === 'projectOnly' ? projectOnly : overview;
    } else if (url.pathname.endsWith('/system/ping')) data = { app: 'test', status: 'UP', time: '', javaVersion: '17' };
    else if (url.pathname.endsWith('/system/db-check')) data = { ok: true, message: '' };
    else if (url.pathname.endsWith('/auth/me')) data = { empNo: 'TEST', name: '测试账号', workStatus: '在职' };
    else if (url.pathname.endsWith('/auth/notify-permission')) data = permission;
    else if (url.pathname.endsWith('/notify/send')) {
      const request = route.request();
      const payload = request.postDataJSON();
      notifications.push({ method: request.method(), payload });
      notifyReceived();
      await notifyGate;
      if (notifyFailure) return route.fulfill({ status: 500, json: { code: 500, msg: '通知发送失败，请稍后重试', data: null } });
      data = payload.messages.length;
    } else { errors.push(`Unexpected API request: ${url.pathname}`); return route.abort(); }
    await route.fulfill({ json: { code: 0, msg: 'ok', data } });
  });
  const projectKpi = app.locator('.kpi-card').filter({ has: app.locator('.kpi-label', { hasText: '项目异常数' }) });
  const value = () => projectKpi.locator('.kpi-value').innerText();
  const waitValue = expected => app.waitForFunction(expected => {
    const card = [...document.querySelectorAll('.kpi-card')].find(el => el.querySelector('.kpi-label')?.textContent === '项目异常数');
    return card?.querySelector('.kpi-value')?.textContent?.trim() === expected;
  }, expected);
  const rows = app.locator('#sec-project-anomaly tbody tr');
  const modal = app.locator('.project-anomaly-modal');
  const search = app.getByPlaceholder('工号 / 姓名');
  const section = app.locator('#sec-project-anomaly');
  const exportButton = section.getByRole('button', { name: '导出 Excel', exact: true });
  const notifyButton = section.getByRole('button', { name: '发送通知', exact: true });
  const confirmation = app.locator('.n-dialog');
  const globalExport = app.locator('.filters-card').getByRole('button', { name: '导出 Excel', exact: true });
  const workbookOf = async (button) => {
    const downloadPromise = app.waitForEvent('download');
    await button.click();
    const download = await downloadPromise;
    return XLSX.read(await readFile(await download.path()), { type: 'buffer' });
  };
  const sheetRows = (workbook, name) => XLSX.utils.sheet_to_json(workbook.Sheets[name], { header: 1 });
  const waitNotifyIdle = () => app.waitForFunction(() => !document.querySelector('#sec-project-anomaly .n-button--loading'));
  const exportRows = async () => {
    const downloadPromise = app.waitForEvent('download');
    await exportButton.click();
    const download = await downloadPromise;
    check(/^人员项目异常明细_\d{8}_\d{4}\.xlsx$/.test(download.suggestedFilename()), '导出文件名不正确');
    const workbook = XLSX.read(await readFile(await download.path()), { type: 'buffer' });
    check(workbook.SheetNames.join(',') === '人员项目异常明细', '应只导出项目异常人员汇总');
    return XLSX.utils.sheet_to_json(workbook.Sheets[workbook.SheetNames[0]], { header: 1 });
  };
  const select = async (label, option) => {
    await app.locator('.field').filter({ has: app.locator('label', { hasText: new RegExp(`^${label}$`) }) }).locator('.n-base-selection').click();
    await app.locator('.n-base-select-menu:visible .n-base-select-option').filter({ hasText: new RegExp(`^${option}$`) }).click();
    await app.locator('.n-base-select-menu:visible').waitFor({ state: 'hidden' });
  };
  try {
    await app.goto('http://localhost:5173');
    await app.locator('.sub').filter({ hasText: '数据截至' }).waitFor();
    check(await value() === '7', `项目异常应为7，实际为 ${await value()}`);
    check(await rows.count() === 3, '应包含3名异常人员（含无考勤及未匹配人员）');
    check(await exportButton.count() === 1, '项目异常板块头部应有导出 Excel 按钮');
    check(await notifyButton.count() === 0, '无权限时必须隐藏发送通知按钮');
    const exported = await exportRows();
    check(exported.length === 5, '应导出条件、表头和全部3名异常人员');
    check(exported[0][0].includes('2026-12'), '导出应保留日期筛选说明');
    check(exported[1].join(',') === '工号,姓名,类型,薪资,状态,生效入职,离职日期,项目不存在数,项目日期不匹配数', '项目异常导出列不正确');
    check(JSON.stringify(exported[2]) === JSON.stringify(['TEST001', '测试甲', 'IDL', '月薪', '在职', '2026-01-01', '', 1, 3]), '导出基本信息和分类次数不正确');
    check((await app.locator('.kpi-value').allTextContents()).join(',') === '1,1,1,0,1,7', '原工时指标不应受项目异常影响');
    check(await app.locator('.kpi-label').count() === 6, '保留6张卡且不显示已隐藏卡片');
    check((await projectKpi.innerText()).includes('不存在 3') && (await projectKpi.innerText()).includes('日期不匹配 4'), '卡片分类数量不一致');
    await rows.filter({ hasText: 'TEST001' }).click();
    await modal.waitFor();
    check(await modal.locator('tbody tr').count() === 4, '测试甲弹窗应为4条异常');
    const goneRow = modal.locator('tbody tr').filter({ hasText: '报告保存的项目名称' });
    for (const [column, text] of [[1, 'GONE'], [2, '报告保存的项目名称']]) {
      const button = goneRow.locator('td').nth(column).getByRole('button', { name: '复制', exact: true });
      check(await button.count() === 1, `项目${column === 1 ? '编码' : '名称'}应有复制按钮`);
      await button.click();
      check(await app.evaluate(() => navigator.clipboard.readText()) === text, `复制内容应为${text}`);
      check(await modal.isVisible(), '复制不能关闭或切换弹窗');
    }
    await onPreview(app, 'detail');
    const body = await modal.innerText();
    for (const reason of ['项目不存在', '开始日期缺失', '填报日期早于项目开始日期', '填报日期晚于项目结束日期', '未结束', '报告保存的项目名称']) check(body.includes(reason), `明细缺少${reason}`);
    await app.keyboard.press('Escape');
    await modal.waitFor({ state: 'hidden' });
    await search.fill('test002');
    await waitValue('2');
    check(await rows.count() === 1, '工号筛选应保留无考勤人员');
    const filteredExport = await exportRows();
    check(filteredExport.length === 3 && filteredExport[2][0] === 'TEST002', 'Excel 只能包含当前筛选人员');
    check(filteredExport[0][0].includes('test002') && filteredExport[2].slice(-2).join(',') === '2,0', 'Excel 筛选说明或数量不正确');
    await rows.first().click();
    await modal.waitFor();
    check(await modal.locator('tbody tr').count() === 2, '同项目跨报告应显示2条');
    await app.keyboard.press('Escape');
    await modal.waitFor({ state: 'hidden' });
    await search.fill('没有这个人');
    await waitValue('0');
    check((await app.locator('#sec-project-anomaly').innerText()).includes('当前筛选条件下没有项目异常记录'), '空筛选应显示无异常提示');
    check(await exportButton.isDisabled(), '空筛选必须禁用导出');
    await search.fill('');
    for (const [label, option, expected] of [['员工类型', 'DL', '2'], ['薪资类型', '时薪', '2'], ['在职状态', '已离职', '2']]) {
      await select(label, option);
      await waitValue(expected);
      check(await rows.count() === 1, `${label}筛选结果有误`);
      await select(label, '全部');
      await waitValue('7');
    }
    await app.locator('#sec-project-anomaly th').filter({ hasText: '项目不存在数' }).click();
    check((await rows.first().innerText()).includes('TEST002'), '不存在数降序排序无效');
    await app.locator('#sec-project-anomaly th').filter({ hasText: '项目不存在数' }).click();
    check((await rows.first().innerText()).includes('TEST003'), '不存在数升序排序无效');
    await search.fill('未匹配测试丙');
    await waitValue('1');
    await rows.first().focus();
    await app.keyboard.press('Enter');
    await modal.waitFor();
    for (const width of [1440, 768, 390]) {
      await app.setViewportSize({ width, height: 1000 });
      const overflow = await modal.evaluate(el => [...el.querySelectorAll('.n-data-table, .n-scrollbar-container, .wh-copy-cell')].some(node => node.scrollWidth > node.clientWidth + 1));
      check(!overflow, `宽度${width}弹窗不应横向滚动`);
    }
    await app.setViewportSize({ width: 1440, height: 1000 });
    await app.keyboard.press('Escape');
    await modal.waitFor({ state: 'hidden' });
    await search.fill('');
    await app.locator('#sec-misfill tbody tr').first().click();
    check((await app.locator('.n-modal').innerText()).includes('工时不符'), '原错填弹窗应保持可用');
    await app.keyboard.press('Escape');
    await select('月份', '2026 年 11 月');
    await app.waitForFunction(() => !document.querySelector('[role="progressbar"]'));
    check(requests.some(query => query.includes('start=2026-11-01') && query.includes('end=2026-11-30')), '月份筛选必须重新查询报告日期范围');
    permission = true;
    mode = 'batch';
    await app.reload();
    await waitValue('9');
    check(await notifyButton.count() === 1, '有权限时项目异常板块应有发送通知按钮');
    await onPreview(app, 'summary');
    await notifyButton.click();
    await confirmation.waitFor();
    check((await confirmation.innerText()).includes('将向 2 名在职人员发送企业微信通知，确认发送？'), '确认人数应排除已离职及未匹配人员');
    check(notifications.length === 0, '确认前不应发送通知');
    await confirmation.getByRole('button', { name: '取消', exact: true }).click();
    await confirmation.waitFor({ state: 'hidden' });
    check(notifications.length === 0, '取消后不应发送通知');
    notifyGate = new Promise(resolve => { releaseNotify = resolve; });
    await notifyButton.click();
    await confirmation.getByRole('button', { name: '发送', exact: true }).click();
    await app.waitForFunction(() => !!document.querySelector('#sec-project-anomaly .n-button--loading'));
    await firstNotification;
    check(notifications.length === 1 && notifications[0].method === 'POST', '多人通知必须只发起一次 POST');
    const messages = notifications[0].payload.messages;
    check(messages.map(row => row.empNo).sort().join(',') === 'TEST001,TEST004', '应包含无考勤在职人员且排除非在职人员');
    const firstMessage = messages.find(row => row.empNo === 'TEST001').msg;
    check(firstMessage.includes('项目不存在1次') && firstMessage.includes('项目日期不匹配3次') && firstMessage.includes('项目异常涉及1天：2026-12-03'), '同日多项目必须按次数提示，日期去重');
    const secondMessage = messages.find(row => row.empNo === 'TEST004').msg;
    check(secondMessage.includes('无考勤在职丁') && secondMessage.includes('项目不存在1次') && secondMessage.includes('项目日期不匹配1次') && secondMessage.includes('项目异常涉及2天：2026-12-02,2026-12-04'), '通知应包含姓名、分类次数和有序日期');
    releaseNotify();
    await app.getByText('已发送 2 条通知', { exact: true }).waitFor();
    await confirmation.waitFor({ state: 'hidden' });
    await waitNotifyIdle();
    await search.fill('test004');
    await waitValue('2');
    notifyFailure = true;
    await notifyButton.click();
    check((await confirmation.innerText()).includes('将向 1 名在职人员发送企业微信通知，确认发送？'), '通知必须跟随当前筛选');
    await confirmation.getByRole('button', { name: '发送', exact: true }).click();
    await app.getByText('通知发送失败，请稍后重试', { exact: true }).waitFor();
    await confirmation.waitFor({ state: 'hidden' });
    await waitNotifyIdle();
    check(notifications.length === 2 && notifications[1].payload.messages.length === 1 && notifications[1].payload.messages[0].empNo === 'TEST004', '筛选后不应通知其他人员或自动重试');
    check(await notifyButton.isEnabled(), '通知失败后应恢复可操作状态');
    notifyFailure = false;
    await search.fill('test002');
    await waitValue('2');
    check(await notifyButton.isDisabled() && await exportButton.isEnabled(), '只有离职人员时可导出但不能通知');
    await search.fill('test003');
    await waitValue('1');
    check(await notifyButton.isDisabled(), '未匹配人员不能通知');
    await search.fill('无结果');
    await waitValue('0');
    check(await notifyButton.isDisabled() && await exportButton.isDisabled(), '无筛选结果时两个按钮都应禁用');
    await search.fill('');
    await app.locator('#sec-misfill').getByRole('button', { name: '发送通知', exact: true }).click();
    await confirmation.getByRole('button', { name: '发送', exact: true }).click();
    await app.getByText('已发送 1 条通知', { exact: true }).waitFor();
    await confirmation.waitFor({ state: 'hidden' });
    check(notifications.length === 3 && notifications[2].payload.messages[0].msg.endsWith('错填1天：2026-12-03'), '原错填通知语义不应改变');
    mode = 'blank';
    await app.reload();
    await waitValue('7');
    await rows.filter({ hasText: 'TEST002' }).click();
    await modal.waitFor();
    for (const row of await modal.locator('tbody tr').all()) {
      for (const column of [1, 2]) {
        const cell = row.locator('td').nth(column);
        check((await cell.innerText()).trim() === '-' && await cell.getByRole('button').count() === 0, '空项目编码/名称只显示占位符，不提供复制');
      }
    }
    await app.keyboard.press('Escape');
    await modal.waitFor({ state: 'hidden' });
    mode = 'projectOnly';
    await app.reload();
    await waitValue('7');
    check(await globalExport.isEnabled(), '仅项目异常有数据时全局导出应可用');
    const combined = await workbookOf(globalExport);
    check(combined.SheetNames.join(',') === '人员缺填明细,人员错填明细,人员项目异常明细', '全局导出应包含三个明细Sheet');
    check(sheetRows(combined, '人员缺填明细').length === 2, '缺填无数据时Sheet保留表头且无数据行');
    check(sheetRows(combined, '人员错填明细').length === 2, '错填无数据时Sheet保留表头且无数据行');
    const combinedProject = sheetRows(combined, '人员项目异常明细');
    check(combinedProject.length === 5 && combinedProject[2][0] === 'TEST001', '全局导出的项目异常Sheet应含人员汇总');
    mode = 'empty';
    await app.reload();
    await waitValue('0');
    check((await app.locator('#sec-project-anomaly').innerText()).includes('当前筛选条件下没有项目异常记录'), '空数据应显示无异常');
    check(await exportButton.isDisabled() && await notifyButton.isDisabled(), '空数据不可导出或通知');
    check(await globalExport.isDisabled(), '三类明细全空时全局导出应禁用');
    mode = 'error';
    await app.reload();
    await app.getByText('分析数据加载失败', { exact: true }).waitFor();
    check(await value() === '-', '请求失败不可伪装0');
    check(await exportButton.isDisabled() && await notifyButton.isDisabled(), '数据失败不可导出或通知');
    mode = 'loading';
    await app.reload();
    await app.getByRole('progressbar').waitFor();
    check(await value() === '-', '加载时应显示占位符');
    check((await projectKpi.innerText()).includes('数据加载中'), '加载时应显示加载提示');
    check(await exportButton.isDisabled() && await notifyButton.isDisabled(), '首次加载不可导出或通知');
    release();
    await waitValue('7');
    check(errors.length === 0, `浏览器错误: ${errors.join('; ')}`);
    return {
      passed: true,
      scenarios: ['counts', 'attendance-independent', 'details', 'filters', 'sorting', 'keyboard', 'responsive', 'misfill-regression', 'date-range', 'empty', 'error', 'loading', 'export-all', 'export-filtered', 'notify-permission', 'notify-cancel', 'notify-batch-active-only', 'notify-dates-counts', 'notify-loading', 'notify-filtered', 'notify-error', 'notify-no-targets', 'misfill-notify-regression', 'copy-values', 'copy-empty'],
      errors,
    };
  } finally {
    release();
    releaseNotify();
    await context.close();
  }
}
