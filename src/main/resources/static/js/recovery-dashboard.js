// --- 1. THEMED NOTIFICATION FUNCTION (Replaces alert()) ---
/**
 * Shows a custom, themed notification box instead of using alert().
 * @param {string} message - The message to display.
 */
function showNotification(message) {
    const notificationBox = document.getElementById('notification-box');
    if (!notificationBox) return;

    notificationBox.textContent = message;
    notificationBox.classList.add('show');

    // Hide after 3 seconds
    setTimeout(() => {
        notificationBox.classList.remove('show');
    }, 3000);
}

// --- 2. SCROLL ANIMATION IMPLEMENTATION (From Homepage) ---
document.addEventListener('DOMContentLoaded', function() {
    // Select all animation classes from the CSS
    const animatedElements = document.querySelectorAll('.fade-in, .slide-in-left, .slide-in-right, .scale-in, .slide-in-up');

    // Function to check if element is in viewport
    function isInViewport(element) {
        const rect = element.getBoundingClientRect();
        // Check if 90% of the element's top is visible OR 10% of the bottom is visible
        return (
            rect.top <= (window.innerHeight || document.documentElement.clientHeight) * 0.9 &&
            rect.bottom >= 0
        );
    }

    // Function to handle scroll events and apply visibility
    function checkScroll() {
        animatedElements.forEach(element => {
            if (isInViewport(element)) {
                element.classList.add('visible');
            }
        });
    }

    // Initial check and event listener setup
    checkScroll();
    window.addEventListener('scroll', checkScroll);

    // Prevent default form submission on search input
    const searchInput = document.querySelector('.search-box input');
    if (searchInput) {
        searchInput.addEventListener('keypress', function(e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                showNotification(`Searching for: ${this.value}...`);
            }
        });
    }
});
