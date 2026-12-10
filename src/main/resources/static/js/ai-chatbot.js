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
            <button class="ai-chatbot-toggle" type="button" aria-label="NIC assistant"
                    aria-expanded="false" aria-controls="nic-ai-chat-panel">${iconMessage()}</button>
            <section class="ai-chatbot-panel" id="nic-ai-chat-panel" aria-labelledby="nic-ai-chat-title">
                <header class="ai-chatbot-header">
                    <div>
                        <div class="ai-chatbot-title" id="nic-ai-chat-title">NIC AI Assistant</div>
                        <div class="ai-chatbot-status" role="status"></div>
                    </div>
                    <button class="ai-chatbot-close" type="button" aria-label="Close NIC assistant">&times;</button>
                </header>
                <div class="ai-chatbot-body">
                    <div class="ai-chatbot-questions" role="group" aria-label="Quick questions">
                        <button type="button">New NIC documents?</button>
                        <button type="button">NIC renew karanna monawada one?</button>
                        <button type="button">Lost NIC process</button>
                    </div>
                    <div class="ai-chatbot-messages" role="log" aria-label="Conversation"></div>
                </div>
                <form class="ai-chatbot-form">
                    <input class="ai-chatbot-input" type="text" aria-label="Message" maxlength="1000"
                           placeholder="Ask about your NIC" autocomplete="off">
                    <button class="ai-chatbot-send" type="submit" aria-label="Send message">${iconSend()}</button>
                </form>
            </section>
        `;

        document.body.appendChild(wrapper);

        const toggle = wrapper.querySelector('.ai-chatbot-toggle');
        const close = wrapper.querySelector('.ai-chatbot-close');
        const body = wrapper.querySelector('.ai-chatbot-body');
        const messages = wrapper.querySelector('.ai-chatbot-messages');
        const form = wrapper.querySelector('.ai-chatbot-form');
        const input = wrapper.querySelector('.ai-chatbot-input');
        const send = wrapper.querySelector('.ai-chatbot-send');
        const status = wrapper.querySelector('.ai-chatbot-status');
        const questions = wrapper.querySelectorAll('.ai-chatbot-questions button');
        let history = [];

        messages.appendChild(createMessage('Ayubowan! Ask in Sinhala, English, or Singlish. Keep NIC numbers and payment details out of chat.', 'bot'));

        function setOpen(open) {
            wrapper.classList.toggle('open', open);
            toggle.setAttribute('aria-expanded', String(open));
            (open ? input : toggle).focus();
        }

        async function submitMessage(text) {
            if (!text || send.disabled) return;

            const userMessage = createMessage(text, 'user');
            messages.appendChild(userMessage);
            input.value = '';
            send.disabled = true;
            questions.forEach(question => { question.disabled = true; });
            status.textContent = 'Thinking...';
            body.scrollTop = body.scrollHeight;

            try {
                const response = await fetch('/api/ai/chat', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ message: text, history })
                });
                const payload = await response.json();
                const data = window.unwrapApiResponse?.(payload) ?? payload?.data ?? payload;
                if (!response.ok || typeof data?.reply !== 'string' || !data.reply.trim()) {
                    throw new Error('Chat request failed');
                }

                messages.appendChild(createMessage(data.reply, 'bot'));
                history = [
                    ...history,
                    { role: 'user', text },
                    { role: 'assistant', text: data.reply.slice(0, 4000) }
                ].slice(-10);
                status.textContent = data.source === 'fallback' ? 'NIC FAQ' : '';
            } catch (_) {
                userMessage.remove();
                if (!input.value) input.value = text;
                status.textContent = 'Message could not be sent. Try again.';
            } finally {
                send.disabled = false;
                questions.forEach(question => { question.disabled = false; });
                body.scrollTop = body.scrollHeight;
            }
        }

        toggle.addEventListener('click', () => setOpen(!wrapper.classList.contains('open')));
        close.addEventListener('click', () => setOpen(false));
        wrapper.addEventListener('keydown', (event) => {
            if (event.key === 'Escape' && wrapper.classList.contains('open')) setOpen(false);
        });
        form.addEventListener('submit', (event) => {
            event.preventDefault();
            submitMessage(input.value.trim());
        });
        questions.forEach(question => {
            question.addEventListener('click', () => {
                input.focus();
                submitMessage(question.textContent.trim());
            });
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', init);
    } else {
        init();
    }
})();
