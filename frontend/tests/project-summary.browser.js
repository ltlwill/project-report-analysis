import { readFile } from 'node:fs/promises';
import * as XLSX from 'xlsx';

export default async function testProjectSummary(page, onPreview = async () => {}) {
  const context = await page.context().browser().newContext({ viewport: { width: 1440, height: 1000 } });
  await context.grantPermissions(['clipboard-read', 'clipboard-write'], { origin: 'http://localhost:5173' });
  const app = await context.newPage();
  const errors = [];
  app.on('pageerror', (error) => errors.push(error.message));
  const check = (ok, message) => { if (!ok) throw new Error(message); };
  const summaries = [
    { projectCode: 'P-004', projectName: '项目丁', specModel: 'M-D', productType: '产品D', startDate: '2026-04-01', endDate: '2026-04-30', totalWorkHours: 0, times: 0 },
    { projectCode: 'P-002', projectName: '项目乙', specModel: 'M-B', productType: null, startDate: '2026-03-01', endDate: null, totalWorkHours: 0, times: 0 },
    { projectCode: 'P-003', projectName: '项目丙', specModel: null, productType: '产品C', startDate: '2026-02-01', endDate: '2026-02-28', totalWorkHours: 3.2, times: 2 },
    { projectCode: 'P-001', projectName: '项目甲', specModel: 'M-A', productType: '产品A', startDate: '2026-01-01', endDate: '2026-06-30', totalWorkHours: 12.5, times: 6 },
  ];
  const base = {
    meta: {
      generatedAt: '2026-12-07T00:00:00Z', dateStart: '2026-12-01', dateEnd: '2026-12-31', totalDates: 0,
      months: ['2026-12'], persons: 0, expected: 0, filled: 0,
      stats: { rosterPersons: 0, hrRows: 0, transferApplied: 0, badTransfer: 0, noHrMatch: 0, outsideRangeDays: 0,
        leftPersons: 0, monthlyPersons: 0, hourlyPersons: 0, monthly: { expected: 0, filled: 0 },
        hourly: { expected: 0, filled: 0 }, mismatch: 0, monthlyRestDays: 0, holidayDays: 0 },
    },
    dates: [], persons: [], personDays: [], extraDays: [],
    neverReporter: [
      { empNo: 'XH8888', name: '未填人员', empType: 'IDL', expected: 3, salType: '月薪', status: '在职', hire: '2026-01-01', leave: null },
    ],
    projectAnomalyPersons: [], projectAnomalies: [],
  };
  const overview = { ...base, projectSummaries: summaries };
  const empty = { ...base, projectSummaries: [] };
  let mode = 'loaded';
  let release;
  const gate = new Promise((resolve) => { release = resolve; });
  await context.addInitScript(() => {
    localStorage.setItem('wh_token', 'isolated-ui-test');
    localStorage.setItem('wh_user', JSON.stringify({ empNo: 'TEST', name: '测试账号' }));
  });
  await app.route('http://localhost:5173/api/**', async (route) => {
    const url = new URL(route.request().url());
    let data;
    if (url.pathname.endsWith('/analysis/overview')) {
      if (mode === 'loading') await gate;
      if (mode === 'error') return route.fulfill({ status: 500, json: { code: 500, msg: '分析数据加载失败', data: null } });
      data = mode === 'empty' ? empty : overview;
    } else if (url.pathname.endsWith('/system/ping')) data = { app: 'test', status: 'UP', time: '', javaVersion: '17' };
    else if (url.pathname.endsWith('/system/db-check')) data = { ok: true, message: '' };
    else if (url.pathname.endsWith('/auth/me')) data = { empNo: 'TEST', name: '测试账号', workStatus: '在职' };
    else if (url.pathname.endsWith('/auth/notify-permission')) data = false;
    else { errors.push(`Unexpected API request: ${url.pathname}`); return route.abort(); }
    await route.fulfill({ json: { code: 0, msg: 'ok', data } });
  });
  const section = app.locator('#sec-project-summary');
  const rows = section.locator('tbody tr');
  const exportButton = section.getByRole('button', { name: '导出 Excel', exact: true });
  const filter = (label) => section.locator('.n-radio-button', { hasText: label });
  const waitRows = (count) => app.waitForFunction((count) => {
    return document.querySelectorAll('#sec-project-summary tbody tr').length === count;
  }, count);
  const codes = async () => {
    const all = await rows.all();
    return Promise.all(all.map(async (row) => (await row.locator('td').first().innerText()).trim()));
  };
  const exportRows = async () => {
    const downloadPromise = app.waitForEvent('download');
    await exportButton.click();
    const download = await downloadPromise;
    check(/^项目填报汇总_\d{8}_\d{4}\.xlsx$/.test(download.suggestedFilename()), '导出文件名不正确');
    const workbook = XLSX.read(await readFile(await download.path()), { type: 'buffer' });
    check(workbook.SheetNames.join(',') === '项目填报汇总', '应只导出项目填报汇总Sheet');
    return XLSX.utils.sheet_to_json(workbook.Sheets[workbook.SheetNames[0]], { header: 1 });
  };
  try {
    await app.goto('http://localhost:5173');
    await app.locator('.sub').filter({ hasText: '数据截至' }).waitFor();
    await waitRows(4);
    check(await section.locator('h2').innerText() === '项目填报汇总', '最下方应有项目填报汇总板块');
    const headers = (await section.locator('thead th').allInnerTexts()).map((text) => text.trim()).filter(Boolean);
    check(headers.join(',') === '项目编号,项目名称,业务线,开始日期,结束日期,工时汇总,填报次数', `列不正确: ${headers.join(',')}`);
    check(await section.getByRole('button', { name: '发送通知', exact: true }).count() === 0, '项目填报汇总不应有发送通知');
    check((await app.locator('.anchor-nav').innerText()).includes('项目汇总'), '锚点导航应包含项目汇总');
    check((await app.locator('.anchor-nav').innerText()).includes('从未填报'), '锚点导航应包含从未填报');
    const bottom = await app.evaluate(() => {
      const summary = document.getElementById('sec-project-summary');
      const never = document.getElementById('sec-never');
      return summary && never
        ? summary.getBoundingClientRect().top - never.getBoundingClientRect().bottom >= 8
        : false;
    });
    check(bottom, '项目填报汇总应位于页面最下方且与上方板块留有间距');
    check((await section.innerText()).includes('共 4 个项目 · 有工时 2 个 · 无工时 2 个'), '汇总统计不正确');
    const rowP002 = rows.filter({ hasText: 'P-002' });
    check((await rowP002.innerText()).includes('未结束'), '结束日期为空应显示未结束');
    check(await rowP002.locator('.n-tag').count() === 1, '未结束应使用标签展示');
    check((await rowP002.innerText()).includes('0.0'), '无工时项目应显示0.0');
    const rowP003 = rows.filter({ hasText: 'P-003' });
    check((await rowP003.innerText()).includes('3.2'), '有工时项目应显示工时合计');
    const rowP001 = rows.filter({ hasText: 'P-001' });
    for (const [nth, text, label] of [[0, 'P-001', '项目编号'], [1, '项目甲', '项目名称']]) {
      const button = rowP001.locator('td').nth(nth).getByRole('button', { name: '复制', exact: true });
      check(await button.count() === 1, `${label}应有复制按钮`);
      await button.click();
      check(await app.evaluate(() => navigator.clipboard.readText()) === text, `${label}复制内容不正确`);
    }
    const neverRow = app.locator('#sec-never tbody tr').filter({ hasText: 'XH8888' });
    const neverNoButton = neverRow.locator('td').nth(0).getByRole('button', { name: '复制', exact: true });
    check(await neverNoButton.count() === 1, '未填报工号应有复制按钮');
    await neverNoButton.click();
    check(await app.evaluate(() => navigator.clipboard.readText()) === 'XH8888', '未填报工号复制内容不正确');
    const neverNameButton = neverRow.locator('td').nth(1).getByRole('button', { name: '复制', exact: true });
    check(await neverNameButton.count() === 1, '未填报姓名应有复制按钮');
    await neverNameButton.click();
    check(await app.evaluate(() => navigator.clipboard.readText()) === '未填人员', '未填报姓名复制内容不正确');
    const bizSelect = section.locator('.n-select');
    await bizSelect.click();
    await bizSelect.locator('input').fill('产品A');
    await app.waitForFunction(() => document.querySelectorAll('.n-base-select-option').length === 1);
    check((await app.locator('.n-base-select-option').innerText()).includes('产品A'), '业务线下拉应支持关键词搜索');
    await app.locator('.n-base-select-option').click();
    await waitRows(1);
    check((await codes()).join(',') === 'P-001', '业务线筛选结果不正确');
    check((await section.innerText()).includes('共 1 个项目 · 有工时 1 个 · 无工时 0 个'), '业务线筛选后统计未同步');
    const bizExported = await exportRows();
    check(bizExported[0][0].includes('业务线 产品A'), '导出条件应注明业务线筛选');
    check(bizExported.slice(2).map((row) => row[0]).join(',') === 'P-001', '业务线筛选导出内容不正确');
    await bizSelect.hover();
    await section.locator('.n-base-clear').click();
    await waitRows(4);
    await section.locator('h2').click();
    check((await bizSelect.innerText()).includes('全部业务线'), '清空业务线应即时查看全部业务线');
    check((await section.innerText()).includes('共 4 个项目 · 有工时 2 个 · 无工时 2 个'), '清空业务线后统计未恢复');
    await onPreview(app, 'summary');
    await filter('有工时').click();
    await waitRows(2);
    check((await codes()).sort().join(',') === 'P-001,P-003', '有工时筛选结果不正确');
    check((await section.innerText()).includes('共 2 个项目 · 有工时 2 个 · 无工时 0 个'), '有工时筛选后统计未同步');
    const exported = await exportRows();
    check(exported.length === 4, '导出应含条件、表头和2个有工时项目');
    check(exported[0][0].includes('有工时') && exported[0][0].includes('02项目类'), '导出条件应注明项目口径与工时筛选');
    check(exported[1].join(',') === '项目编号,项目名称,业务线,开始日期,结束日期,工时汇总(小时),填报次数', '导出列不正确');
    check(exported.slice(2).map((row) => row[0]).sort().join(',') === 'P-001,P-003', '导出内容应跟随当前筛选');
    await filter('无工时').click();
    await waitRows(2);
    check((await codes()).sort().join(',') === 'P-002,P-004', '无工时筛选结果不正确');
    check((await section.innerText()).includes('共 2 个项目 · 有工时 0 个 · 无工时 2 个'), '无工时筛选后统计未同步');
    await filter('全部').click();
    await waitRows(4);
    check((await rows.first().innerText()).includes('P-001'), '默认应按工时汇总降序排序');
    const defaultExported = await exportRows();
    check(defaultExported.slice(2).map((row) => row[0]).join(',') === 'P-001,P-003,P-004,P-002', '默认降序导出顺序应与页面一致');
    await section.locator('thead th').filter({ hasText: '工时汇总' }).click();
    check((await rows.first().innerText()).includes('0.0'), '工时汇总升序排序无效');
    const hoursAscExported = await exportRows();
    check(hoursAscExported.slice(2).map((row) => row[0]).join(',') === 'P-004,P-002,P-003,P-001', '工时汇总升序导出顺序应与页面一致');
    await section.locator('thead th').filter({ hasText: '工时汇总' }).click();
    check((await rows.first().innerText()).includes('P-004'), '取消工时汇总排序应恢复默认顺序');
    await section.locator('thead th').filter({ hasText: '开始日期' }).click();
    check((await rows.first().innerText()).includes('P-004'), '开始日期降序排序无效');
    await section.locator('thead th').filter({ hasText: '开始日期' }).click();
    check((await rows.first().innerText()).includes('P-001'), '开始日期升序排序无效');
    await section.locator('thead th').filter({ hasText: '填报次数' }).click();
    check((await rows.first().innerText()).includes('P-001') && (await rows.first().innerText()).includes('6'), '填报次数降序排序无效');
    const timesDescExported = await exportRows();
    check(timesDescExported.slice(2).map((row) => row[0]).join(',') === 'P-001,P-003,P-004,P-002', '填报次数降序导出顺序应与页面一致');
    await section.locator('thead th').filter({ hasText: '填报次数' }).click();
    check((await rows.first().innerText()).includes('0.0'), '填报次数升序排序无效');
    const timesAscExported = await exportRows();
    check(timesAscExported.slice(2).map((row) => row[0]).join(',') === 'P-004,P-002,P-003,P-001', '填报次数升序导出顺序应与页面一致');
    mode = 'empty';
    await app.reload();
    await waitRows(0);
    await section.getByText('当前筛选条件下没有项目填报汇总数据').waitFor();
    check(await exportButton.isDisabled(), '空数据应禁用导出');
    mode = 'error';
    await app.reload();
    await app.getByText('分析数据加载失败', { exact: true }).waitFor();
    await waitRows(0);
    check(await exportButton.isDisabled(), '数据失败应禁用导出');
    mode = 'loading';
    await app.reload();
    await app.getByRole('progressbar').waitFor();
    check(await exportButton.isDisabled(), '加载中应禁用导出');
    release();
    await waitRows(4);
    check(errors.length === 0, `浏览器错误: ${errors.join('; ')}`);
    return {
      passed: true,
      scenarios: ['render', 'columns', 'bottom', 'footer', 'empty-values', 'copy-summary', 'copy-never', 'biz-line',
        'filter-has', 'filter-none', 'export-filtered', 'sort-hours', 'sort-start', 'sort-times', 'export-sort', 'empty', 'error', 'loading'],
      errors,
    };
  } finally {
    release();
    await context.close();
  }
}
