(function() {
    const maxBytes = 5 * 1024 * 1024;
    const fileTypes = new Set(['application/pdf', 'image/jpeg', 'image/png']);
    const manualFallback = 'Document scanning is unavailable. You can still fill in the form manually.';

    window.initNicOcr = function(form, fileInput, fields) {
        const button = form.querySelector('#ocrScanButton');
        const status = form.querySelector('#ocrStatus');
        let scan = null;

        function updateButton() {
            button.disabled = Boolean(scan) || !fileInput.files.length;
            button.setAttribute('aria-busy', String(Boolean(scan)));
        }

        function cancelScan() {
            if (scan) {
                scan.abort();
                scan = null;
                status.textContent = '';
            }
            updateButton();
        }

        updateButton();
        fileInput.addEventListener('change', () => {
            cancelScan();
            status.textContent = '';
        });
        form.addEventListener('submit', cancelScan);
        Object.values(fields).forEach(field => {
            field.addEventListener('input', () => field.classList.remove('ocr-filled'));
        });

        button.addEventListener('click', async () => {
            const file = fileInput.files[0];
            if (!file || scan) return;
            if (!fileTypes.has(file.type) || file.size === 0 || file.size > maxBytes) {
                status.textContent = 'Choose a PDF, JPG, or PNG document up to 5 MB, or fill in the form manually.';
                return;
            }

            const request = new AbortController();
            scan = request;
            updateButton();
            status.textContent = 'Scanning document…';

            const body = new FormData();
            body.append('file', file);
            try {
                const response = await fetch('/api/ai/ocr/extract', {
                    method: 'POST',
                    headers: window.authHeaders(),
                    body,
                    signal: request.signal
                });
                const payload = await response.json().catch(() => null);
                if (request.signal.aborted) return;
                if (!response.ok) {
                    status.textContent = payload?.message || manualFallback;
                    return;
                }
                const result = window.unwrapApiResponse(payload);
                let filled = 0;
                for (const [key, field] of Object.entries(fields)) {
                    const value = result?.[key];
                    if (field.value.trim() || typeof value !== 'string' || !value.trim()) continue;
                    field.value = value.trim();
                    if (!field.value) continue;
                    field.dispatchEvent(new Event('change', { bubbles: true }));
                    field.classList.add('ocr-filled');
                    filled++;
                }
                const confidence = result?.confidence;
                const score = Number.isFinite(confidence) && confidence >= 0 && confidence <= 1
                    ? `OCR confidence: ${Math.round(confidence * 100)}%. ` : '';
                status.textContent = filled
                    ? `${score}Review the highlighted details before submitting.`
                    : `${score}No empty fields could be filled. You can enter the details manually.`;
            } catch (_) {
                if (!request.signal.aborted) status.textContent = manualFallback;
            } finally {
                if (scan === request) {
                    scan = null;
                    updateButton();
                }
            }
        });
    };
})();
