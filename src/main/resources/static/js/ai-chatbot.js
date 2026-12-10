(function() {
    if (window.__nicAiChatbotLoaded) return;
    window.__nicAiChatbotLoaded = true;

    function iconMessage() {
        return '<svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="M21 12a8 8 0 0 1-8 8H7l-4 3v-5.2A7.96 7.96 0 0 1 5 4h8a8 8 0 0 1 8 8Z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/><path d="M8 11h8M8 15h5" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>';
    }

    function iconSend() {
        return '<svg viewBox="0 0 24 24" fill="none" aria-hidden="true"><path d="m4 12 16-8-5 16-3-7-8-1Z" stroke="currentColor" stroke-width="2" stroke-linejoin="round"/><path d="m12 13 8-9" stroke="currentColor" stroke-width="2" stroke-linecap="round"/></svg>';
    }

    function createMessage(text, type) {
        const bubble = document.createElement('div');
        bubble.className = `ai-chatbot-message ${type}`;
        bubble.textContent = text;
        return bubble;
    }

    function init() {
        const wrapper = document.createElement('div');
        wrapper.className = 'ai-chatbot';
        wrapper.innerHTML = `
            <button class="ai-chatbot-toggle" type="button" aria-label="Open AI assistant">${iconMessage()}</button>
            <section class="ai-chatbot-panel" aria-label="AI NIC assistant">
                <header class="ai-chatbot-header">
                    <div>
                        <div class="ai-chatbot-title">NIC AI Assistant</div>
                        <div class="ai-chatbot-status">Ask about applications, documents, payments</div>
                    </div>
                    <button class="ai-chatbot-close" type="button" aria-label="Close AI assistant">&times;</button>
                </header>
                <div class="ai-chatbot-messages"></div>
                <form class="ai-chatbot-form">
                    <input class="ai-chatbot-input" type="text" maxlength="1000" placeholder="Ask NIC help..." autocomplete="off">
                    <button class="ai-chatbot-send" type="submit" aria-label="Send message">${iconSend()}</button>
                </form>
            </section>
        `;

        document.body.appendChild(wrapper);

        const toggle = wrapper.querySelector('.ai-chatbot-toggle');
        const close = wrapper.querySelector('.ai-chatbot-close');
        const messages = wrapper.querySelector('.ai-chatbot-messages');
        const form = wrapper.querySelector('.ai-chatbot-form');
        const input = wrapper.querySelector('.ai-chatbot-input');
        const send = wrapper.querySelector('.ai-chatbot-send');
        const status = wrapper.querySelector('.ai-chatbot-status');

        messages.appendChild(createMessage('Ayubowan! NIC application, renewal, lost NIC, documents, photo rules, payment, or status gena ahanna.', 'bot'));

        toggle.addEventListener('click', () => {
            wrapper.classList.toggle('open');
            if (wrapper.classList.contains('open')) input.focus();
        });

        close.addEventListener('click', () => wrapper.classList.remove('open'));

        form.addEventListener('submit', async (event) => {
            event.preventDefault();
            const text = input.value.trim();
            if (!text) return;

            messages.appendChild(createMessage(text, 'user'));
            input.value = '';
            send.disabled = true;
            status.textContent = 'Thinking...';
            messages.scrollTop = messages.scrollHeight;

            try {
                const response = await fetch('/api/ai/chat', {
                    method: 'POST',
                    headers: window.authHeaders ? window.authHeaders({ 'Content-Type': 'application/json' }) : { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ message: text, page: window.location.pathname.split('/').pop() || 'home.html' })
                });

                if (!response.ok) {
                    throw new Error('Chat request failed');
                }

                const data = await response.json();
                messages.appendChild(createMessage(data.reply || 'Sorry, mata dan answer ekak denna bari una.', 'bot'));
                status.textContent = data.aiPowered ? 'Gemini powered' : 'Local NIC FAQ mode';
            } catch (_) {
                messages.appendChild(createMessage('Sorry, assistant service eka temporarily unavailable. Please try again.', 'bot'));
                status.textContent = 'Offline';
            } finally {
                send.disabled = false;
                input.focus();
                messages.scrollTop = messages.scrollHeight;
            }
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
