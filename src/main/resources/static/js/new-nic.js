// Form validation and functionality
document.addEventListener('DOMContentLoaded', function() {
    const form = document.getElementById('nicForm');
    const nameWithInitialsInput = document.getElementById('nameWithInitials');
    const genderInputs = document.querySelectorAll('input[name="gender"]');
    const ageInput = document.getElementById('age');
    const civilStatusInput = document.getElementById('civilStatus');
    const professionInput = document.getElementById('profession');
    const birthdateInput = document.getElementById('birthdate');
    const addressInput = document.getElementById('address');
    const contactNumberInput = document.getElementById('contactNumber');
    const birthCertificateInput = document.getElementById('birthCertificate');
    const photoInput = document.getElementById('photo');
    const submitBtn = form.querySelector('button[type="submit"]');
    const paymentBtn = document.getElementById('paymentBtn');
    const helpBtn = document.getElementById('helpBtn');
    let formSubmitted = false;
    let applicationId = null;

    // Age validation
    ageInput.addEventListener('change', function() {
        if (this.value < 18) {
            this.setCustomValidity('You must be at least 18 years old to apply for an NIC');
        } else {
            this.setCustomValidity('');
        }
    });

    // Birthdate validation to ensure user is at least 18
    birthdateInput.addEventListener('change', function() {
        const birthdate = new Date(this.value);
        const today = new Date();
        let age = today.getFullYear() - birthdate.getFullYear();
        const monthDiff = today.getMonth() - birthdate.getMonth();

        if (monthDiff < 0 || (monthDiff === 0 && today.getDate() < birthdate.getDate())) {
            age--;
        }

        if (age < 18) {
            this.setCustomValidity('You must be at least 18 years old to apply for an NIC');
            ageInput.value = '';
        } else {
            this.setCustomValidity('');
            ageInput.value = age;
        }
    });

    // File validation for birth certificate
    birthCertificateInput.addEventListener('change', function() {
        const file = this.files[0];
        if (file) {
            const fileType = file.type;
            if (!['application/pdf', 'image/jpeg', 'image/png'].includes(fileType)) {
                this.setCustomValidity('Please upload a PDF, JPG, or PNG file');
                this.value = '';
            } else if (file.size > 5 * 1024 * 1024) { // 5MB limit
                this.setCustomValidity('File size must be less than 5MB');
                this.value = '';
            } else {
                this.setCustomValidity('');
            }
        }
    });

    // File validation for photo (JPEG or PNG only)
    photoInput.addEventListener('change', function() {
        const file = this.files[0];
        if (file) {
            const fileType = file.type;
            if (fileType !== 'image/jpeg' && fileType !== 'image/png') {
                this.setCustomValidity('Please upload a JPEG or PNG image only');
                this.value = '';
            } else if (file.size > 2 * 1024 * 1024) { // 2MB limit
                this.setCustomValidity('File size must be less than 2MB');
                this.value = '';
            } else {
                this.setCustomValidity('');
            }
        }
    });

    window.initNicOcr(form, birthCertificateInput, {
        fullName: nameWithInitialsInput,
        dateOfBirth: birthdateInput,
        address: addressInput
    });

    // Form submission
    form.addEventListener('submit', async function(e) {
        e.preventDefault();
        if (submitBtn.disabled) {
            return;
        }

        // Basic validation
        if (!this.checkValidity()) {
            this.reportValidity();
            return;
        }

        // Determine selected gender
        let genderValue = '';
        genderInputs.forEach(input => { if (input.checked) genderValue = input.value; });

        // Prepare multipart form data matching backend API
        const formData = new FormData();
        formData.append('nameWithInitials', (nameWithInitialsInput.value || '').trim());
        formData.append('gender', genderValue);
        formData.append('age', ageInput.value);
        formData.append('civilStatus', civilStatusInput.value);
        formData.append('profession', (professionInput.value || '').trim());
        formData.append('birthdate', birthdateInput.value);
        formData.append('address', (addressInput.value || '').trim());
        formData.append('contactNumber', (contactNumberInput.value || '').trim());
        if (birthCertificateInput.files[0]) {
            formData.append('birthCertificate', birthCertificateInput.files[0]);
        }
        if (photoInput.files[0]) {
            formData.append('photo', photoInput.files[0]);
        }

        const originalSubmitText = submitBtn.textContent;
        submitBtn.disabled = true;
        submitBtn.textContent = 'Submitting...';

        let data;
        try {
            const response = await fetch('/api/new-nic/submit', {
                method: 'POST',
                headers: getAuthHeaders(),
                body: formData
            });
            data = await response.json().catch(() => null);
            if (!response.ok || !data?.applicationId) {
                throw new Error(data?.message || 'Submission failed');
            }
        } catch (err) {
            submitBtn.disabled = false;
            submitBtn.textContent = originalSubmitText;
            console.error('New NIC submission error:', err);
            alert('Failed to submit New NIC application. ' + (err.message || 'Please try again.'));
            return;
        }

        applicationId = data.applicationId;
        formSubmitted = true;
        submitBtn.textContent = 'Submitted';
        paymentBtn.disabled = false;
        alert(data.message || 'New NIC application submitted successfully!');
        document.querySelector('.payment-section').scrollIntoView({ behavior: 'smooth' });
    });

    // Payment button functionality
    paymentBtn.addEventListener('click', function() {
        if (formSubmitted && applicationId) {
            window.location.href = `paymentGateway.html?type=new&appId=${encodeURIComponent(applicationId)}`;
        } else {
            alert('Please submit your application first before making a payment.');
        }
    });

    // Help button functionality
    helpBtn.addEventListener('click', function() {
        // Show help information
        alert('Need help with your application?\n\n1. Ensure all fields are filled accurately\n2. Upload a PDF, JPG, or PNG birth certificate (max 5MB)\n3. Upload JPEG/PNG for photo (max 2MB)\n4. You must be 18 years or older to apply\n\nFor further assistance, please contact our support team.');
    });

    // Scroll animation implementation
    const animatedElements = document.querySelectorAll('.fade-in');

    // Function to check if element is in viewport
    function isInViewport(element) {
        const rect = element.getBoundingClientRect();
        return (
            rect.top <= (window.innerHeight || document.documentElement.clientHeight) * 0.9 &&
            rect.bottom >= 0
        );
    }

    // Function to handle scroll events
    function checkScroll() {
        animatedElements.forEach(element => {
            if (isInViewport(element)) {
                element.classList.add('visible');
            }
        });
    }

    // Initial check
    checkScroll();

    // Listen for scroll events
    window.addEventListener('scroll', checkScroll);
});

function getAuthHeaders() {
    try {
        const token = localStorage.getItem('authToken');
        return token ? { 'X-Auth-Token': token } : {};
    } catch (_) {
        return {};
    }
}
