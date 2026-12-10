(function() {
    const photoTypes = new Set(['image/jpeg', 'image/png']);
    const maxBytes = 5 * 1024 * 1024;
    const unavailable = 'Photo checks are unavailable. You can still submit your application.';
    const items = {
        singleFace: 'Single Face',
        eyesAndFraming: 'Eyes & Framing',
        sharp: 'Sharpness',
        plainBackground: 'Plain Background'
    };

    window.initNicPhotoValidation = function(input) {
        const panel = document.createElement('div');
        panel.className = 'photo-validation';
        panel.hidden = true;
        panel.innerHTML = `
            <img class="photo-preview" alt="Selected NIC photo preview" hidden>
            <div class="photo-checklist" role="region" aria-label="Photo checklist">
                <div class="photo-checklist-header">
                    <h3>Photo checklist</h3>
                    <button type="button" class="photo-recheck">Re-check Photo</button>
                </div>
                <ul class="photo-checklist-items">
                    ${Object.entries(items).map(([key, label]) =>
                        `<li><span>${label}</span><span class="photo-badge" data-check="${key}"></span></li>`).join('')}
                </ul>
                <p class="photo-check-status" role="status"></p>
                <ul class="photo-check-issues" hidden></ul>
            </div>
        `;
        input.parentElement.append(panel);

        const preview = panel.querySelector('.photo-preview');
        const recheck = panel.querySelector('.photo-recheck');
        const status = panel.querySelector('.photo-check-status');
        const issues = panel.querySelector('.photo-check-issues');
        const badges = panel.querySelectorAll('.photo-badge');
        let previewUrl;
        let request;

        function showBadges(label, checks) {
            for (const badge of badges) {
                const passed = checks?.[badge.dataset.check];
                badge.textContent = checks ? (passed ? 'Pass' : 'Needs attention') : label;
                badge.dataset.state = checks ? (passed ? 'pass' : 'fail') : 'neutral';
            }
        }

        function showIssues(messages = []) {
            issues.replaceChildren();
            for (const message of messages) {
                const item = document.createElement('li');
                item.textContent = message;
                issues.append(item);
            }
            issues.hidden = messages.length === 0;
        }

        function clear() {
            request?.abort();
            request = null;
            if (previewUrl) URL.revokeObjectURL(previewUrl);
            previewUrl = null;
            preview.removeAttribute('src');
            preview.hidden = true;
            panel.hidden = true;
            input.setCustomValidity('');
        }

        async function checkPhoto() {
            const file = input.files[0];
            if (!file || !previewUrl || request) return;
            const current = new AbortController();
            request = current;
            recheck.disabled = true;
            status.textContent = 'Checking photo…';
            showBadges('Checking');
            showIssues();
            const body = new FormData();
            body.append('file', file);

            try {
                const response = await fetch('/api/ai/photo/validate', {
                    method: 'POST',
                    headers: window.authHeaders(),
                    body,
                    signal: current.signal
                });
                const payload = await response.json().catch(() => null);
                if (current.signal.aborted) return;
                if (!response.ok) {
                    showBadges('Not checked');
                    status.textContent = payload?.message || unavailable;
                    return;
                }

                const result = window.unwrapApiResponse(payload);
                if (result?.status === 'unavailable' || !result?.checks || typeof result.valid !== 'boolean') {
                    showBadges('Unavailable');
                    status.textContent = unavailable;
                    return;
                }
                showBadges('', {
                    ...result.checks,
                    eyesAndFraming: result.checks.eyesVisible && result.checks.centered
                });
                status.textContent = result.valid
                    ? 'The photo passed the automated checks.'
                    : 'Photo needs attention. Review the guidance below before submitting.';
                showIssues(Array.isArray(result.issues) ? result.issues : []);
            } catch (_) {
                if (!current.signal.aborted) {
                    showBadges('Unavailable');
                    status.textContent = unavailable;
                }
            } finally {
                if (request === current) {
                    request = null;
                    recheck.disabled = false;
                }
            }
        }

        function selectPhoto() {
            clear();
            const file = input.files[0];
            if (!file) return;
            panel.hidden = false;
            if (!photoTypes.has(file.type) || file.size === 0 || file.size > maxBytes) {
                const guidance = 'Choose a JPG or PNG photo up to 5 MB.';
                if (input.required) input.setCustomValidity(guidance);
                recheck.disabled = true;
                showBadges('Not checked');
                showIssues();
                status.textContent = guidance;
                return;
            }
            previewUrl = URL.createObjectURL(file);
            preview.src = previewUrl;
            preview.hidden = false;
            checkPhoto();
        }

        recheck.addEventListener('click', checkPhoto);
        input.addEventListener('change', selectPhoto);
        input.form.addEventListener('reset', clear);
        if (input.files.length) selectPhoto();
    };
})();
