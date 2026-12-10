(function() {
    const levels = new Set(['LOW', 'MEDIUM', 'HIGH']);
    const services = { NEW: 'New NIC', RENEW: 'Renew NIC', LOST: 'Lost NIC' };
    let rows = new Map();
    let panel;
    let pending;
    let state = 'idle';

    function renderRisk(cell, result) {
        cell.replaceChildren();
        if (!result || !levels.has(result.riskLevel) || !Number.isFinite(result.riskScore)) {
            cell.textContent = state === 'loading' ? 'Scoring…' : 'Unavailable';
            return;
        }
        const badge = document.createElement('span');
        badge.className = 'ai-risk-badge';
        badge.dataset.level = result.riskLevel;
        badge.textContent = `${result.riskLevel} · ${result.riskScore}%`;
        cell.append(badge);
        if (Array.isArray(result.reasons) && result.reasons.length) {
            const tags = document.createElement('ul');
            tags.className = 'ai-risk-reasons';
            for (const reason of result.reasons) {
                const tag = document.createElement('li');
                tag.textContent = reason;
                tags.append(tag);
            }
            cell.append(tags);
        }
    }

    function renderCells(root = document) {
        for (const cell of root.querySelectorAll('[data-nic-risk]')) {
            renderRisk(cell, rows.get(cell.dataset.nicRisk));
        }
    }

    function renderList(applications) {
        const body = panel.querySelector('tbody');
        if (!body) return;
        body.replaceChildren();
        if (!applications.length) {
            const cell = body.insertRow().insertCell();
            cell.colSpan = 4;
            cell.textContent = state === 'ready' ? 'No applications to review.' : 'Risk overview unavailable.';
            return;
        }
        for (const app of applications) {
            const row = body.insertRow();
            for (const text of [`${services[app.type] || app.type} #${app.applicationId}`,
                app.applicantName || '—', app.status || '—']) {
                row.insertCell().textContent = text;
            }
            renderRisk(row.insertCell(), app);
        }
    }

    function renderOverview(data) {
        for (const count of panel.querySelectorAll('[data-risk-count]')) {
            count.textContent = data?.summary?.[count.dataset.riskCount] ?? '—';
        }
        panel.querySelector('[data-risk-services]').textContent = data
            ? Object.entries(services).map(([type, name]) =>
                `${name} ${data.serviceBreakdown?.[type]?.totalApplications ?? 0}`).join(' · ')
            : '';
        renderList(data?.applications || []);
        renderCells();
    }

    async function loadOverview() {
        const status = panel.querySelector('[role="status"]');
        const button = panel.querySelector('button');
        state = 'loading';
        button.disabled = true;
        status.textContent = 'Scoring applications…';
        renderCells();
        try {
            const response = await fetch('/api/ai/admin/risk-overview', {
                headers: authHeaders({ 'Accept': 'application/json' })
            });
            if (!response.ok) throw new Error('Risk overview unavailable');
            const data = unwrapApiResponse(await response.json());
            if (!data?.summary || !Array.isArray(data.applications)) throw new Error('Invalid risk overview');
            rows = new Map(data.applications.map(app => [`${app.type}:${app.applicationId}`, app]));
            state = 'ready';
            renderOverview(data);
            status.textContent = data.model === 'local-rules-v1' ? 'Using local scoring rules.' : '';
        } catch (_) {
            rows = new Map();
            state = 'unavailable';
            renderOverview(null);
            status.textContent = 'Risk overview unavailable. Refresh to try again.';
        } finally {
            button.disabled = false;
        }
    }

    function refresh() {
        if (!panel) return;
        if (!pending) pending = loadOverview().finally(() => { pending = null; });
        return pending;
    }

    window.nicRiskInsights = { refresh, renderCells };

    document.addEventListener('DOMContentLoaded', () => {
        panel = document.querySelector('[data-nic-insights]');
        if (!panel) return;
        panel.classList.add('ai-risk-insights');
        panel.innerHTML = `
            <div class="ai-risk-heading">
                <h2>AI Fraud &amp; Application Insights</h2>
                <button type="button">Refresh insights</button>
            </div>
            <dl class="ai-risk-kpis">
                <div><dt>Total Reviewed</dt><dd data-risk-count="totalApplications">—</dd></div>
                <div><dt>High-Risk Flagged</dt><dd data-risk-count="highRiskCount">—</dd></div>
                <div><dt>Medium-Risk</dt><dd data-risk-count="mediumRiskCount">—</dd></div>
                <div><dt>Low-Risk</dt><dd data-risk-count="lowRiskCount">—</dd></div>
            </dl>
            <p class="ai-risk-note" data-risk-services></p>
            <p class="ai-risk-note">Use these signals to prioritize manual review. Scores are a review aid.</p>
            <p class="ai-risk-note" role="status"></p>
            ${panel.dataset.nicInsights === 'table' ? `
                <div class="ai-risk-table-wrap">
                    <table class="ai-risk-table" aria-label="Application risk overview">
                        <thead><tr><th>Application</th><th>Applicant</th><th>Status</th><th>AI Risk</th></tr></thead>
                        <tbody></tbody>
                    </table>
                </div>
            ` : ''}
        `;
        panel.querySelector('button').addEventListener('click', refresh);
        refresh();
    });
})();
