/* ==================== 鲜天麻智能分级系统 前端逻辑（对话式 + 多天麻） ==================== */
(function () {
    'use strict';
    const $ = id => document.getElementById(id);

    let fileImage = null;
    let currentRecord = null;      // 最近一次判定记录（对话/标注上下文）
    let currentItems = [];         // 多天麻结果数组
    let activeBlock = null;        // 最近一次结果块 DOM（标注/放大作用于它）
    let addMarkMode = false;
    let zoomRecord = null;         // 放大弹窗当前对应的判定记录（缺陷标记随图放大）
    let zoomToken = 0;             // 避免重复放大时旧图片加载完成后覆盖新图

    /* ---------- 工具 ---------- */
    function toast(msg) {
        const t = $('toast');
        t.textContent = msg; t.hidden = false;
        clearTimeout(toast._timer);
        toast._timer = setTimeout(() => { t.hidden = true; }, 2800);
    }
    async function api(url, options) {
        const res = await fetch(url, options);
        return await res.json();
    }
    function esc(s) {
        if (s == null) return '';
        return String(s).replace(/[&<>"']/g, c => ({
            '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
        }[c]));
    }
    function parseArr(s) { try { return JSON.parse(s || '[]'); } catch { return []; } }
    function pct(r) { return ((r || 0) * 100).toFixed(1) + '%'; }
    function overlayUrl(path) { return '/uploads/' + (path || '') + '?t=' + Date.now(); }

    /* ---------- 导航切换 ---------- */
    document.querySelectorAll('.nav-item').forEach(btn => {
        btn.addEventListener('click', () => {
            document.querySelectorAll('.nav-item').forEach(b => b.classList.remove('active'));
            btn.classList.add('active');
            const v = btn.dataset.view;
            $('viewGrade').hidden = v !== 'grade';
            $('viewHistory').hidden = v !== 'history';
            if (v === 'history') loadHistory();
        });
    });

    /* ---------- 模型状态 ---------- */
    (async function loadEngine() {
        try {
            const r = await api('/api/model/status');
            const d = r.data || {};
            const active = d.active ? '✅ 真实模型已就绪' : '⚠️ 模拟/降级';
            $('engineBadge').textContent = active + ' · ' + (d.engine || '');
            const py = d.pythonDetail && d.pythonDetail.engine;
            $('sideEngine').textContent = py ? py.engine : (d.engine || '—');
        } catch { $('engineBadge').textContent = '模型状态未知'; }
    })();

    /* ---------- 图片预览 ---------- */
    $('fileImage').addEventListener('change', function () {
        const file = this.files[0];
        if (!file) return;
        fileImage = file;
        const reader = new FileReader();
        reader.onload = e => {
            $('previewImage').src = e.target.result;
            $('boxImage').classList.add('filled');
            $('changeImage').textContent = '重新选择';
        };
        reader.readAsDataURL(file);
    });

    /* ---------- 可选字段：输入估算提示 ---------- */
    function refreshEstimateTip() {
        const w = $('weight').value.trim(), l = $('length').value.trim();
        if (!w && !l) $('estimateTip').textContent = '💡 单重与长径均留空：将按主体像素面积估算克重与长径（仅供参考）。';
        else if (!w) $('estimateTip').textContent = '💡 单重留空：将按像素估算克重；长径采用你输入的值。';
        else if (!l) $('estimateTip').textContent = '💡 长径留空：将按像素估算长径；单重采用你输入的值。';
        else $('estimateTip').textContent = '✓ 已输入实测单重与长径，将用于判定依据。';
    }
    $('weight').addEventListener('input', refreshEstimateTip);
    $('length').addEventListener('input', refreshEstimateTip);

    /* ---------- 表单校验：仅图片必填 ---------- */
    function validateForm() {
        const errs = [];
        if (!fileImage) errs.push('请上传样品照片');
        const w = $('weight').value.trim(), l = $('length').value.trim();
        if (w && (isNaN(+w) || +w <= 0 || +w > 1000)) errs.push('单重须为 0~1000 之间');
        if (l && (isNaN(+l) || +l <= 0 || +l > 300)) errs.push('长径须为 0~300 之间');
        return errs;
    }

    /* ---------- 对话消息渲染 ---------- */
    function addBotMessage(html) {
        const wrap = document.createElement('div');
        wrap.className = 'chat-msg bot';
        wrap.innerHTML = '<div class="avatar">🤖</div><div class="bubble">'
            + '<div class="bubble-name">分级助手</div><div class="result-block">'
            + html + '</div></div>';
        $('chatThread').appendChild(wrap);
        wrap.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
        return wrap;
    }
    function addUserMessage(text) {
        const wrap = document.createElement('div');
        wrap.className = 'chat-msg user';
        wrap.innerHTML = '<div class="avatar">🙂</div><div class="bubble">'
            + '<div class="bubble-name">我</div>' + esc(text) + '</div>';
        $('chatThread').appendChild(wrap);
        wrap.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
    }
    function thinking() {
        const wrap = addBotMessage('<span class="thinking">正在检测并生成解释…</span>');
        return wrap;
    }

    /* ---------- 图片对比区（原图 + 标记叠加图），单/多天麻通用 ---------- */
    function imageCompareHtml(rec, overlaySrc, originSrc, overlayLabel) {
        return ''
            + '<div class="img-compare">'
            + '<div class="img-box">'
            + '<div class="cap"><span>原始样品照片</span>'
            + '<button class="zoom-link" data-zoom="origin" data-zoom-src="' + originSrc + '">放大</button></div>'
            + '<img src="' + originSrc + '" alt="原图" data-zoom="origin" data-zoom-src="' + originSrc + '"></div>'
            + '<div class="img-box">'
            + '<div class="cap"><span>' + overlayLabel + '</span>'
            + '<button class="zoom-link" data-zoom="mask" data-zoom-src="' + overlaySrc + '">放大</button></div>'
            + '<div class="mask-stage js-overlay-stage">'
            + '<img class="js-overlay-img" src="' + overlaySrc + '" alt="叠加图" data-zoom="mask" data-zoom-src="' + overlaySrc + '">'
            + '<div class="mark-layer js-mark-layer"></div>'
            + '</div></div></div>'
            + '<div class="mask-toolbar">'
            + '<button class="btn btn-sm js-add-mark" type="button">➕ 新增标注</button>'
            + '<button class="btn btn-sm btn-ghost js-cancel-add" type="button" hidden>退出新增</button>'
            + '<span class="mask-hint js-mark-hint">点击缺陷编号可取消/恢复标注</span>'
            + '</div>';
    }

    /* ---------- 结果块：单个天麻 ---------- */
    // 颜色画像：把 Python 侧的颜色实测压成 2~4 字标签，异常时标红
    function colorTag(c) {
        if (!c) return { text: '—', warn: false };
        if (c.indexOf('深褐') >= 0 || c.indexOf('黑褐') >= 0 || c.indexOf('发黑') >= 0)
            return { text: '深褐/发黑', warn: true };
        if (c.indexOf('褐变') >= 0 || c.indexOf('黄褐') >= 0)
            return { text: '黄褐偏深', warn: true };
        if (c.indexOf('黄白') >= 0) return { text: '黄白', warn: false };
        return { text: '—', warn: false };
    }

    function colorMetricHtml(profile) {
        const t = colorTag(profile);
        return '<div class="metric' + (t.warn ? ' est' : '') + '" title="' + esc(profile || '') + '">'
            + '<b style="font-size:15px' + (t.warn ? ';color:#c0392b' : '') + '">' + t.text + '</b>'
            + '<span>色泽</span></div>';
    }

    function singleResultHtml(rec) {
        const estW = rec.weightEstimated ? '（像素估算）' : '';
        const estL = rec.lengthEstimated ? '（像素估算）' : '';
        const basis = parseArr(rec.basis);
        const overlaySrc = overlayUrl(rec.maskOverlayPath);
        const originSrc = overlayUrl(rec.image);
        let html = ''
            + '<div class="grade-row">'
            + '<div class="grade-chip"><span class="lbl">参考等级</span>' + esc(rec.referenceGrade || '—') + '</div>'
            + '<div class="metric"><b>' + pct(rec.defectRatio) + '</b><span>瑕疵占比</span></div>'
            + '<div class="metric"><b>' + (rec.confidence != null ? rec.confidence.toFixed(2) : '—') + '</b><span>置信度</span></div>'
            + '<div class="metric' + (rec.weightEstimated ? ' est' : '') + '"><b>' + (rec.weight || '—') + 'g</b><span>单重' + estW + (rec.weight > 0 ? ' · ' + (1000 / rec.weight).toFixed(1) + ' 个/kg' : '') + '</span></div>'
            + '<div class="metric' + (rec.lengthEstimated ? ' est' : '') + '"><b>' + (rec.length || '—') + 'mm</b><span>长径' + estL + '</span></div>'
            + colorMetricHtml(rec.colorProfile)
            + '</div>'
            + imageCompareHtml(rec, overlaySrc, originSrc, '分割掩码叠加图')
            + '<div><strong>判定依据：</strong><ul class="basis-mini">'
            + (basis.length ? basis.map(b => '<li>' + esc(b) + '</li>').join('') : '<li>暂无</li>')
            + '</ul></div>'
            + '<div><strong>缺陷描述：</strong>' + esc(rec.defectDescription || '—') + '</div>'
            + '<div><strong>处理建议：</strong>' + esc(rec.suggestion || '—') + '</div>'
            + (rec.reviewStatus === '待复核' ? '<div style="color:var(--warn)">⚠️ ' + esc(rec.reviewReason || '建议人工复核') + '</div>' : '')
            + '<div class="review-actions" style="display:flex;gap:8px;flex-wrap:wrap;margin-top:6px">'
            + '<button class="btn btn-sm js-adopt">采纳结论</button>'
            + '<select class="btn-sm js-override-grade"><option>特级</option><option>一级</option><option>二级</option><option>三级</option><option>四级</option><option>病虫害</option></select>'
            + '<input type="text" class="btn-sm js-override-reason" placeholder="改判原因" style="flex:1;min-width:120px">'
            + '<button class="btn btn-sm btn-warn js-override">人工改判</button>'
            + '</div>';
        return html;
    }

    /* ---------- 结果块：多个天麻（逐项复核 + 一键采纳） ---------- */
    function isMultiResult(rec) {
        return (rec && (rec.tuberCount || 1) > 1 && parseArr(rec.itemsJson).length > 1);
    }
    function itemConfidence(it) {
        const ex = it.explanation || {};
        const v = it.confidence != null ? it.confidence : ex.confidence;
        return v == null || v === '' ? '—' : Number(v).toFixed(2);
    }
    function multiResultHtml(rec) {
        const items = parseArr(rec.itemsJson || '[]');
        let rows = items.map(it => {
            const worst = !it.partial && it.referenceGrade === rec.referenceGrade;
            return '<tr data-index="' + esc(it.index) + '">'
                + '<td>天麻 ' + esc(it.index)
                + (it.partial ? ' <span class="pk" title="只入镜一角或面积过小，测不准重量，不计入主记录判定">局部入镜</span>' : '')
                + '</td>'
                + '<td class="g ' + (worst ? 'g-worst' : '') + '">' + esc(it.referenceGrade || '—')
                + ((() => { const c = colorTag(it.colorProfile); return c.warn ? '<br><span class="pk" style="color:#c0392b">' + c.text + '</span>' : ''; })())
                + '</td>'
                + '<td>' + esc(it.finalGrade || '—') + '</td>'
                + '<td>' + it.defectPercent + '%</td>'
                + '<td>' + it.defectCount + '</td>'
                + '<td>' + itemConfidence(it) + '</td>'
                + '<td>' + (it.estWeight || '—') + 'g*' + (it.perKg ? '<br><span class="pk">' + it.perKg + '/kg</span>' : '') + '</td>'
                + '<td>' + (it.estLength || '—') + 'mm*</td>'
                + '<td>' + statusTag(it.reviewStatus || '待复核') + '</td>'
                + '<td class="row-actions">'
                + '<button class="btn btn-sm js-adopt-item" data-index="' + esc(it.index) + '">采纳</button> '
                + '<button class="btn btn-sm btn-ghost js-override-item" data-index="' + esc(it.index) + '">改判</button>'
                + '</td></tr>';
        }).join('');
        const overviewSrc = overlayUrl(rec.overviewPath || rec.maskOverlayPath);
        const originSrc = overlayUrl(rec.image);
        return ''
            + '<div class="multi-head"><div>✅ 检测到 <strong>' + (rec.tuberCount || items.length) + '</strong> 个天麻，逐个检测结果如下（* 为像素估算）：</div>'
            + '<button class="btn btn-sm js-adopt-all">✅ 一键采纳全部</button></div>'
            + '<div class="table-scroll"><table class="tuber-table"><thead><tr><th>编号</th><th>参考等级</th><th>最终等级</th><th>瑕疵占比</th>'
            + '<th>缺陷数</th><th>置信度</th><th>估重</th><th>估长径</th><th>复核状态</th><th>操作</th></tr></thead>'
            + '<tbody>' + rows + '</tbody></table></div>'
            + imageCompareHtml(rec, overviewSrc, originSrc, '多目标总览（编号对应表格；红点为缺陷）')
            + '<div><strong>综合判定依据（Qwen）：</strong><ul class="basis-mini">'
            + parseArr(rec.basis).map(b => '<li>' + esc(b) + '</li>').join('') + '</ul></div>'
            + '<div style="font-size:12px;color:var(--muted)">主记录等级取<strong>完整个体</strong>中等级最差的天麻（' + esc(rec.finalGrade || rec.referenceGrade || '')
            + '）；标“局部入镜”的是背景里只入镜一角的天麻，测不准重量，不参与主记录判定。每行可单独采纳或改判；总览图编号对应全部天麻的缺陷，点击编号可取消/恢复或新增标注。</div>';
    }

    /* ---------- 缺陷标记渲染（结果块与放大弹窗共用，单/多天麻通用） ---------- */
    function defectNum(d) { return d.gid != null ? d.gid : d.id; }
    function defectX(d) { return d.gx != null ? d.gx : d.cx; }
    function defectY(d) { return d.gy != null ? d.gy : d.cy; }

    function renderMarksInto(layer, rec, inZoom) {
        if (!layer || !rec) return;
        layer.innerHTML = '';
        parseArr(rec.defects).forEach(d => {
            const num = defectNum(d);
            const x = defectX(d), y = defectY(d);
            if (num == null || x == null || y == null) return;
            const mark = document.createElement('div');
            mark.className = 'mark ' + (d.source === 'MANUAL' ? 'manual' : 'auto') + (d.active ? '' : ' inactive');
            mark.dataset.num = String(num);
            mark.textContent = num;
            mark.style.left = (x * 100) + '%';
            mark.style.top = (y * 100) + '%';
            mark.title = '缺陷 ' + num
                + (d.tuber ? '（天麻' + d.tuber + '）' : '')
                + (d.active ? '，点击取消' : '，已取消，点击恢复');
            mark.addEventListener('click', e => {
                e.stopPropagation();
                if (inZoom) toggleZoomMark(num);
                else toggleMark(num);
            });
            layer.appendChild(mark);
        });
    }
    function renderMarks() {
        if (!activeBlock || !currentRecord) return;
        renderMarksInto(activeBlock.querySelector('.js-mark-layer'), currentRecord, false);
        syncCursor();
    }
    function findResultBlock(id) {
        return Array.from(document.querySelectorAll('.result-block'))
            .find(el => String(el.dataset.recordId || '') === String(id));
    }
    function syncCursor() {
        if (!activeBlock) return;
        const stage = activeBlock.querySelector('.js-overlay-stage');
        if (stage) stage.classList.toggle('adding', addMarkMode);
        const add = activeBlock.querySelector('.js-add-mark');
        const cancel = activeBlock.querySelector('.js-cancel-add');
        const hint = activeBlock.querySelector('.js-mark-hint');
        if (add) add.hidden = addMarkMode;
        if (cancel) cancel.hidden = !addMarkMode;
        if (hint) hint.textContent = addMarkMode
            ? '新增模式：点击图上缺陷位置添加'
            : '点击缺陷编号可取消/恢复标注';
    }
    async function toggleDefect(recId, num, reason) {
        return await api('/api/records/' + encodeURIComponent(recId)
            + '/defects/' + encodeURIComponent(num) + '/toggle', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ reason: reason })
        });
    }
    async function toggleMark(id) {
        if (!currentRecord) return;
        const r = await toggleDefect(currentRecord.id, id, '结果块点击标注');
        if (!r.success) { toast(r.message); return; }
        applyAnnotation(r, false);
    }
    function applyAnnotation(resp, reloadImage) {
        currentRecord = resp.data;
        if (reloadImage && activeBlock) {
            const img = activeBlock.querySelector('.js-overlay-img');
            if (img) img.src = overlayUrl(currentRecord.maskOverlayPath);
        }
        renderMarks();
        toast(resp.message || '标注已更新');
    }

    /* ---------- 放大弹窗：缺陷标记跟随叠加图一起放大 ---------- */
    function waitImageReady(img) {
        // 在设置 src 之前调用，确保新图片的 load/error 事件不会漏掉
        return new Promise(resolve => {
            let settled = false;
            const done = () => {
                if (settled) return;
                settled = true;
                img.removeEventListener('load', done);
                img.removeEventListener('error', done);
                resolve();
            };
            img.addEventListener('load', done);
            img.addEventListener('error', done);
            // 同一 URL 重复放大时浏览器可能不再触发 load，补一次完成态检查
            setTimeout(() => { if (img.complete && img.naturalWidth) done(); }, 0);
        });
    }
    async function openMaskZoom(src, recordId) {
        const token = ++zoomToken;
        zoomRecord = null;
        $('markLayerBig').innerHTML = '';
        const img = $('maskImageBig');
        const ready = waitImageReady(img);
        img.src = src;
        $('maskModal').hidden = false;

        let rec = null;
        if (currentRecord && (!recordId || String(currentRecord.id) === String(recordId))) {
            rec = currentRecord;
        } else if (recordId) {
            const r = await api('/api/records/' + encodeURIComponent(recordId));
            if (r.success) rec = r.data;
        }
        await ready;
        if (token !== zoomToken || $('maskModal').hidden || !rec) return;
        zoomRecord = rec;
        renderMarksInto($('markLayerBig'), rec, true);
    }
    async function toggleZoomMark(num) {
        if (!zoomRecord) return;
        const r = await toggleDefect(zoomRecord.id, num, '放大图点击标注');
        if (!r.success) { toast(r.message); return; }
        zoomRecord = r.data;
        renderMarksInto($('markLayerBig'), zoomRecord, true);
        const block = findResultBlock(zoomRecord.id);
        if (block) renderMarksInto(block.querySelector('.js-mark-layer'), zoomRecord, false);
        if (currentRecord && String(currentRecord.id) === String(zoomRecord.id)) currentRecord = zoomRecord;
        toast(r.message || '标注已更新');
    }

    /* ---------- 全局事件委托：放大 / 新增标注 / 采纳 / 改判（一次绑定，永久有效） ---------- */
    document.addEventListener('click', async function (e) {
        // 1) 放大：按钮与图片都带 data-zoom
        const z = e.target.closest('[data-zoom]');
        if (z) {
            e.stopPropagation();
            const src = z.dataset.zoomSrc || (z.tagName === 'IMG' ? z.src : '');
            if (z.dataset.zoom === 'mask') {
                const owner = z.closest('.result-block');
                await openMaskZoom(src, owner && owner.dataset.recordId);
            } else {
                zoomToken++; zoomRecord = null; $('markLayerBig').innerHTML = '';
                $('originImageBig').src = src; $('originModal').hidden = false;
            }
            return;
        }

        const block = e.target.closest('.result-block');
        if (!block) return;
        // 该结果块成为活动块（支持多次判定，标注作用于最后交互的块）
        const recId = block.dataset.recordId;
        if (!recId) return;

        // 2) 新增标注：进入/退出新增模式
        if (e.target.closest('.js-add-mark')) {
            activeBlock = block; addMarkMode = true; syncCursor();
            toast('请点击图上缺陷位置'); return;
        }
        if (e.target.closest('.js-cancel-add')) {
            activeBlock = block; addMarkMode = false; syncCursor(); return;
        }

        // 3) 在叠加图上点击新增标注
        const stage = e.target.closest('.js-overlay-stage');
        if (stage && addMarkMode && activeBlock === block) {
            const img = block.querySelector('.js-overlay-img');
            const rect = img.getBoundingClientRect();
            const cx = (e.clientX - rect.left) / rect.width;
            const cy = (e.clientY - rect.top) / rect.height;
            if (cx < 0 || cx > 1 || cy < 0 || cy > 1) return;
            const r = await api('/api/records/' + encodeURIComponent(recId) + '/defects', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ cx: cx, cy: cy, reason: '人工点击新增' })
            });
            if (!r.success) { toast(r.message); return; }
            addMarkMode = false; applyAnnotation(r, false); toast('已新增缺陷标注');
            return;
        }

        // 4) 多天麻逐项复核 / 一键采纳
        const itemAdopt = e.target.closest('.js-adopt-item');
        if (itemAdopt) { doMultiReview('adopt-item', block, recId, +itemAdopt.dataset.index); return; }
        const itemOverride = e.target.closest('.js-override-item');
        if (itemOverride) { doMultiReview('override-item', block, recId, +itemOverride.dataset.index); return; }
        if (e.target.closest('.js-adopt-all')) { doMultiReview('adopt-all', block, recId); return; }

        // 5) 整张记录采纳 / 人工改判
        if (e.target.closest('.js-adopt')) { doReview('adopt', block, recId); return; }
        if (e.target.closest('.js-override')) { doReview('override', block, recId); return; }
    });

    function refreshResultBlock(block, rec) {
        block.innerHTML = isMultiResult(rec) ? multiResultHtml(rec) : singleResultHtml(rec);
        block.dataset.recordId = rec.id;
        renderMarksInto(block.querySelector('.js-mark-layer'), rec, false);
        addMarkMode = false;
        if (currentRecord && String(currentRecord.id) === String(rec.id)) {
            currentRecord = rec;
            currentItems = parseArr(rec.itemsJson || '[]');
        }
    }
    async function doMultiReview(action, block, id, itemIndex) {
        const base = '/api/records/' + encodeURIComponent(id);
        let r;
        if (action === 'adopt-all') {
            r = await api(base + '/items/adopt-all', { method: 'POST' });
        } else if (action === 'adopt-item') {
            r = await api(base + '/items/' + itemIndex + '/adopt', { method: 'POST' });
        } else {
            const input = window.prompt('改判天麻 ' + itemIndex + '：请输入「等级 原因」（等级可填 特级/一级/二级/三级/四级/病虫害，例如：一级 个头达标）', '一级 ');
            if (!input) return;
            const m = String(input).trim().match(/^(一级|二级|三级)\s+(.+)$/);
            if (!m) { toast('格式应为：一级/二级/三级 + 空格 + 改判原因'); return; }
            r = await api(base + '/items/' + itemIndex + '/override', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ finalGrade: m[1], reason: m[2].trim() })
            });
        }
        if (!r.success) { toast(r.message); return; }
        const rec = r.data;
        refreshResultBlock(block, rec);
        addBotMessage('<div>✓ ' + esc(r.message) + '：最终等级 <strong>' + esc(rec.finalGrade || '') + '</strong></div>');
        loadHistory();
    }

    async function doReview(action, block, id) {
        let r;
        if (action === 'adopt') {
            r = await api('/api/records/' + encodeURIComponent(id) + '/adopt', { method: 'POST' });
        } else {
            const grade = block.querySelector('.js-override-grade').value;
            const reason = block.querySelector('.js-override-reason').value.trim();
            if (!reason) { toast('请填写改判原因'); return; }
            r = await api('/api/records/' + encodeURIComponent(id) + '/override', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({ finalGrade: grade, reason: reason })
            });
        }
        if (!r.success) { toast(r.message); return; }
        refreshResultBlock(block, r.data);
        addBotMessage('<div>✓ ' + esc(r.message) + '：最终等级 <strong>' + esc(r.data.finalGrade || '') + '</strong></div>');
        loadHistory();
    }

    /* ---------- 提交判定 ---------- */
    $('btnSubmit').addEventListener('click', async function () {
        const errs = validateForm();
        if (errs.length) {
            $('formError').innerHTML = errs.map(e => '• ' + esc(e)).join('<br>');
            $('formError').hidden = false; return;
        }
        $('formError').hidden = true;
        const btn = this; btn.disabled = true; btn.textContent = '判定中…';
        addUserMessage('判定这张样品照');
        const wait = thinking();
        try {
            const fd = new FormData(); fd.append('image', fileImage);
            const up = await api('/api/upload', { method: 'POST', body: fd });
            if (!up.success) { wait.remove(); addBotMessage('<div>上传失败：' + esc(up.message) + '</div>'); return; }
            const payload = {
                batchNo: $('batchNo').value, weight: $('weight').value, length: $('length').value,
                origin: $('origin').value, harvestDate: $('harvestDate').value, image: up.data.image
            };
            const result = await api('/api/submit', {
                method: 'POST', headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify(payload)
            });
            wait.remove();
            if (!result.success) { addBotMessage('<div>判定失败：' + esc(result.message) + '</div>'); return; }
            currentRecord = result.data;
            currentItems = parseArr(currentRecord.itemsJson || '[]');
            const isMulti = isMultiResult(currentRecord);
            const wrap = addBotMessage(isMulti ? multiResultHtml(currentRecord) : singleResultHtml(currentRecord));
            // 给结果块打记录编号，供事件委托定位
            const rb = wrap.querySelector('.result-block');
            if (rb) rb.dataset.recordId = currentRecord.id;
            activeBlock = wrap;
            addMarkMode = false;
            renderMarks();
            $('chatSub').textContent = isMulti
                ? '已检出 ' + currentRecord.tuberCount + ' 个天麻'
                : ('等级 ' + (currentRecord.referenceGrade || '—'));
            await loadHistory();
        } catch (e) {
            wait.remove(); addBotMessage('<div>请求失败：' + esc(e.message) + '</div>');
        } finally {
            btn.disabled = false; btn.textContent = '开始判定';
        }
    });

    /* ---------- 对话追问 ---------- */
    async function doAsk() {
        if (!currentRecord) { toast('请先完成一次判定'); return; }
        const q = $('chatInput').value.trim();
        if (!q) { toast('请输入追问内容'); return; }
        $('chatInput').value = '';
        addUserMessage(q);
        const wait = thinking();
        const r = await api('/api/records/' + encodeURIComponent(currentRecord.id) + '/ask', {
            method: 'POST', headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ question: q })
        });
        wait.remove();
        if (!r.success) { addBotMessage('<div>追问失败：' + esc(r.message) + '</div>'); return; }
        addBotMessage('<div>' + esc(r.data.answer || '（无回答）') + '</div>');
        // 对话可能联动了改判/采纳/标注，用后端回传的最新记录刷新整个结果块
        let updated = null;
        try { updated = r.data.record ? JSON.parse(r.data.record) : null; } catch (e) {}
        if (!updated) {
            const d = await api('/api/records/' + encodeURIComponent(currentRecord.id));
            if (d.success) updated = d.data;
        }
        if (updated) {
            currentRecord = updated;
            currentItems = parseArr(updated.itemsJson);
            // 找到这条记录对应的结果块并整块刷新（等级/状态/表格/图都更新）
            const blocks = document.querySelectorAll('.result-block[data-record-id="' + updated.id + '"]');
            const block = blocks[blocks.length - 1] || activeBlock;
            if (block) refreshResultBlock(block, updated);
            else renderMarks();
            loadHistory();
        }
    }
    $('btnAsk').addEventListener('click', doAsk);
    $('chatInput').addEventListener('keydown', e => { if (e.key === 'Enter') doAsk(); });

    /* ---------- 历史查询 ---------- */
    function filterParams() {
        const p = new URLSearchParams();
        const b = $('filterBatch').value.trim(), f = $('filterFrom').value,
            t = $('filterTo').value, g = $('filterGrade').value;
        if (b) p.set('batch', b); if (f) p.set('from', f);
        if (t) p.set('to', t); if (g) p.set('grade', g);
        return p;
    }
    function statusTag(s) {
        const map = { '待复核': ['status-review', '待复核'], '自动通过': ['status-auto', '自动通过'],
            '部分复核': ['status-review', '部分复核'], '已采纳': ['status-ok', '已采纳'],
            '已改判': ['status-override', '已改判'] };
        const m = map[s] || ['status-auto', s];
        return '<span class="status-tag ' + m[0] + '">' + esc(m[1]) + '</span>';
    }
    async function loadHistory() {
        const r = await api('/api/records?' + filterParams().toString());
        const list = r.data || [], box = $('historyList');
        if (!list.length) { box.innerHTML = '<p class="history-empty">暂无记录</p>'; return; }
        box.innerHTML = list.map(rec => {
            const multi = (rec.tuberCount || 1) > 1 ? ' · ' + rec.tuberCount + ' 个天麻' : '';
            const wt = rec.weightEstimated ? 'g*' : 'g';
            return '<div class="history-item" data-id="' + esc(rec.id) + '">'
                + '<div class="history-top"><span class="history-grade">' + esc(rec.finalGrade || rec.referenceGrade || '—') + '</span>'
                + statusTag(rec.reviewStatus) + '</div>'
                + '<div class="history-meta"><span>批次 ' + esc(rec.batchNo || '-') + multi + '</span></div>'
                + '<div class="history-meta"><span>' + esc(rec.weight) + wt + ' / ' + esc(rec.length) + 'mm</span></div>'
                + '<div class="history-meta"><span>' + esc(rec.createdAt) + '</span></div></div>';
        }).join('');
        box.querySelectorAll('.history-item').forEach(el =>
            el.addEventListener('click', () => openDetail(el.dataset.id)));
    }
    $('btnFilter').addEventListener('click', loadHistory);
    $('btnExport').addEventListener('click', () => {
        window.location.href = '/api/export?' + filterParams().toString();
        toast('正在导出 CSV');
    });

    /* ---------- 详情弹窗 ---------- */
    async function openDetail(id) {
        const r = await api('/api/records/' + encodeURIComponent(id));
        if (!r.success) { toast(r.message); return; }
        const rec = r.data;
        const fields = [
            ['记录编号', rec.id], ['批次号', rec.batchNo],
            ['单重', rec.weight + ' g' + (rec.weightEstimated ? '（像素估算）' : '')],
            ['最大长径', rec.length + ' mm' + (rec.lengthEstimated ? '（像素估算）' : '')],
            ['天麻数量', rec.tuberCount || 1], ['产地', rec.origin || '-'], ['采挖日期', rec.harvestDate || '-'],
            ['参考等级', rec.referenceGrade], ['最终等级', rec.finalGrade || '待定'],
            ['瑕疵占比', pct(rec.defectRatio)], ['置信度', rec.confidence != null ? rec.confidence.toFixed(2) : '—'],
            ['引用条文', rec.citedCodes || '-'], ['复核状态', rec.reviewStatus]
        ];
        // 只有真的改判过才叫「改判原因」；待复核里的这段文字是“为什么要复核”，不是修改原因
        if (rec.reviewStatus === '已改判') {
            fields.push(['改判原因', rec.reviewReason || '-']);
        } else if (rec.reviewReason) {
            const lbl = (rec.reviewStatus === '已采纳' || rec.reviewStatus === '部分复核')
                ? '复核说明' : '复核原因';
            fields.push([lbl, rec.reviewReason]);
        }
        fields.push(['创建时间', rec.createdAt]);
        let html = '<div class="detail-grid">';
        fields.forEach(([k, v]) => { html += '<div><div class="k">' + esc(k) + '</div><div class="v">' + esc(v) + '</div></div>'; });
        html += '</div>';
        const items = parseArr(rec.itemsJson);
        if (items.length > 1) {
            html += '<div class="detail-section"><h4>多天麻明细</h4><div class="table-scroll"><table class="tuber-table"><thead><tr>'
                + '<th>编号</th><th>参考等级</th><th>最终等级</th><th>瑕疵占比</th><th>缺陷数</th><th>估重</th><th>估长径</th><th>复核状态</th></tr></thead><tbody>'
                + items.map(it => '<tr><td>天麻 ' + it.index
                    + (it.partial ? ' <span class="pk">局部入镜</span>' : '')
                    + '</td><td class="g">' + esc(it.referenceGrade)
                    + '</td><td>' + esc(it.finalGrade || '—') + '</td><td>' + it.defectPercent + '%</td><td>'
                    + it.defectCount + '</td><td>' + it.estWeight + 'g</td><td>' + it.estLength
                    + 'mm</td><td>' + statusTag(it.reviewStatus || '待复核') + '</td></tr>').join('') + '</tbody></table></div></div>';
        }
        html += '<div class="detail-section"><h4>分割叠加图</h4>'
            + (rec.maskOverlayPath ? '<img src="/uploads/' + esc(rec.maskOverlayPath) + '?t=' + Date.now() + '" alt="掩码">' : '无')
            + '</div>';
        let qa = []; try { qa = JSON.parse(rec.qaLog || '[]'); } catch {}
        if (qa.length) {
            html += '<div class="detail-section"><h4>追问记录</h4>'
                + qa.map(x => '<div class="qa-item"><div><span class="qa-q">🙋 ' + esc(x.q) + '</span></div>'
                    + '<div><span class="qa-a">🤖 ' + esc(x.a) + '</span></div></div>').join('') + '</div>';
        }
        $('detailBody').innerHTML = html;
        $('detailModal').hidden = false;
    }
    $('btnCloseModal').addEventListener('click', () => { $('detailModal').hidden = true; });
    $('detailModal').addEventListener('click', e => { if (e.target === $('detailModal')) $('detailModal').hidden = true; });

    /* ---------- 放大弹窗关闭 ---------- */
    $('btnCloseMaskModal').addEventListener('click', () => { $('maskModal').hidden = true; });
    $('maskModal').addEventListener('click', e => { if (e.target === $('maskModal')) $('maskModal').hidden = true; });
    $('btnCloseOriginModal').addEventListener('click', () => { $('originModal').hidden = true; });
    $('originModal').addEventListener('click', e => { if (e.target === $('originModal')) $('originModal').hidden = true; });

    /* ---------- 初始化 ---------- */
    loadHistory();
})();
