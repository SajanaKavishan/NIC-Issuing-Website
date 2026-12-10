document.addEventListener("DOMContentLoaded", () => {
    const tableBody = document.getElementById("lostnic-table-body");
    const NIC_STATUSES = ['PENDING', 'PROCESSING', 'APPROVED', 'REJECTED', 'DELIVERED'];

    // Fetch data from the backend
    fetch("/api/lost-nic/requests", { headers: authHeaders() })
        .then(response => {
            if (!response.ok) {
                throw new Error("Failed to fetch lost NIC requests");
            }
            return response.json();
        })
        .then(data => {
            // Populate the table with data
            tableBody.replaceChildren();
            if (!data.length) {
                const cell = tableBody.insertRow().insertCell();
                cell.colSpan = 9;
                cell.textContent = 'No lost NIC requests found';
                return;
            }
            data.forEach(request => {
                const row = document.createElement("tr");
                // Store id on row for reliable lookup later
                row.dataset.id = request.id;

                const statusText = normalizeStatus(request.status);
                const statusClass = getStatusClass(statusText);

                // Use small presence icons for the file columns and icon-only action buttons
                const bcIndicator = request.birthCertificatePath ? '<i class="fas fa-paperclip" title="Has Birth Certificate"></i>' : '';
                const prIndicator = request.policeReportPath ? '<i class="fas fa-paperclip" title="Has Police Report"></i>' : '';

                row.innerHTML = `
                    <td>${Number(request.id)}</td>
                    <td>${escapeHtml(request.nicNumber || '')}</td>
                    <td>${escapeHtml(request.lostDate || '')}</td>
                    <td>${escapeHtml(request.contactNumber || '')}</td>
                    <td class="file-cell">${bcIndicator}</td>
                    <td class="file-cell">${prIndicator}</td>
                    <td class="status-cell ${statusClass}">${formatStatusLabel(statusText)}</td>
                    <td data-nic-risk="LOST:${Number(request.id)}"></td>
                    <td>
                        <button class="btn-action btn-view" title="View request" aria-label="View request"><i class="fas fa-eye"></i></button>
                        <button class="btn-action btn-update" title="Edit" aria-label="Edit"><i class="fas fa-edit"></i></button>
                        <button class="btn-action btn-delete" title="Delete" aria-label="Delete"><i class="fas fa-trash"></i></button>
                        <button class="btn-action btn-approve" title="Approve" aria-label="Approve"><i class="fas fa-check"></i></button>
                        <button class="btn-action btn-reject" title="Reject" aria-label="Reject"><i class="fas fa-times"></i></button>
                        <button class="btn-action btn-view-bc" title="View Birth Certificate" aria-label="View Birth Certificate"><i class="fas fa-file-pdf"></i></button>
                        <button class="btn-action btn-view-pr" title="View Police Report" aria-label="View Police Report"><i class="fas fa-file-alt"></i></button>
                    </td>
                `;

                tableBody.prepend(row);
            });

            window.nicRiskInsights.renderCells(tableBody);

            // Add event listeners for Update, Delete, Approve and Reject buttons
            tableBody.addEventListener("click", (event) => {
                const clicked = event.target;

                // If a file-cell (the paperclip icon) was clicked, open modal accordingly
                const fileCell = clicked.closest('td.file-cell');
                if (fileCell) {
                    const row = fileCell.closest('tr');
                    if (!row) return;
                    const id = row.dataset.id;
                    const cellIndex = Array.prototype.indexOf.call(row.children, fileCell);
                    if (cellIndex === 4) { // birthCertificate column
                        openPreview(`/api/lost-nic/${id}/file?type=birthCertificate`);
                        return;
                    }
                    if (cellIndex === 5) { // policeReport column
                        openPreview(`/api/lost-nic/${id}/file?type=policeReport`);
                        return;
                    }
                }

                const target = event.target.closest('button') || event.target; // normalize clicks on <i> or button
                const btn = target && target.tagName === 'BUTTON' ? target : (target ? target.closest('button') : null);
                const row = btn ? btn.closest("tr") : null;
                if (!row) return;
                const id = row.dataset.id;

                if (btn.classList.contains('btn-view')) {
                    const selected = document.getElementById('selectedRequest');
                    const details = selected.querySelectorAll('.detail-value');
                    details[0].textContent = data.find(request => String(request.id) === id)?.fullName || '—';
                    details[1].textContent = row.children[1].textContent;
                    details[2].textContent = row.children[2].textContent;
                    details[3].textContent = row.children[3].textContent;
                    selected.style.display = 'block';
                    selected.classList.add('visible');
                    if (window.innerWidth < 1024) selected.scrollIntoView({ behavior: 'smooth', block: 'start' });
                    showNotification(`Request #${id} opened.`);
                    return;
                }

                // View Birth Certificate
                if (btn.classList.contains('btn-view-bc')) {
                    openPreview(`/api/lost-nic/${id}/file?type=birthCertificate`);
                    return;
                }

                // View Police Report
                if (btn.classList.contains('btn-view-pr')) {
                    openPreview(`/api/lost-nic/${id}/file?type=policeReport`);
                    return;
                }

                // Update handler
                if (btn.classList.contains("btn-update")) {
                    const newNicNumber = prompt("Enter new NIC Number:", row.children[1].textContent);
                    if (!newNicNumber) return;
                    const lostDate = prompt("Lost Date (YYYY-MM-DD):", row.children[2].textContent);
                    if (!lostDate) return;
                    const newContactNumber = prompt("Enter new Contact Number:", row.children[3].textContent);

                    if (newNicNumber && newContactNumber) {
                        // Send update request to the backend (fixed path)
                        fetch(`/api/lost-nic/${id}`, {
                            method: "PUT",
                            headers: authHeaders({ "Content-Type": "application/json" }),
                            body: JSON.stringify({
                                nicNumber: newNicNumber,
                                lostDate,
                                contactNumber: newContactNumber,
                            }),
                        })
                            .then(response => {
                                if (!response.ok) {
                                    throw new Error("Failed to update the request");
                                }
                                return response.json();
                            })
                            .then(updatedRequest => {
                                // Update the table row with new data
                                row.children[1].textContent = updatedRequest.nicNumber || '';
                                row.children[2].textContent = updatedRequest.lostDate || '';
                                row.children[3].textContent = updatedRequest.contactNumber || '';
                                // If server returns status, update it too
                                if (updatedRequest.status) {
                                    setRowStatus(row, updatedRequest.status);
                                }
                                alert("Request updated successfully!");
                                window.nicRiskInsights.refresh();
                            })
                            .catch(error => {
                                console.error("Error updating the request:", error);
                                alert("Failed to update the request. Please try again.");
                            });
                    }
                }

                // Delete handler
                if (btn.classList.contains("btn-delete")) {
                    if (confirm("Are you sure you want to delete this request?")) {
                        // Send delete request to backend (fixed path)
                        fetch(`/api/lost-nic/${id}`, {
                            method: "DELETE",
                            headers: authHeaders()
                        })
                        .then(response => {
                            if (!response.ok) {
                                throw new Error("Failed to delete request");
                            }
                            // Remove row from table
                            row.remove();
                            window.nicRiskInsights.refresh();
                        })
                        .catch(error => {
                            alert(error.message);
                        });
                    }
                }

                // Approve handler
                if (btn.classList.contains("btn-approve")) {
                    if (!confirm('Approve this lost NIC request?')) return;
                    setButtonsDisabled(row, true);
                    updateRequestStatus(id, 'APPROVED')
                        .then(() => {
                            setRowStatus(row, 'APPROVED');
                        })
                        .catch(err => {
                            alert(err.message || 'Failed to approve request');
                        })
                        .finally(() => setButtonsDisabled(row, false));
                }

                // Reject handler
                if (btn.classList.contains("btn-reject")) {
                    if (!confirm('Reject this lost NIC request?')) return;
                    setButtonsDisabled(row, true);
                    updateRequestStatus(id, 'REJECTED')
                        .then(() => {
                            setRowStatus(row, 'REJECTED');
                        })
                        .catch(err => {
                            alert(err.message || 'Failed to reject request');
                        })
                        .finally(() => setButtonsDisabled(row, false));
                }
            });
        })
        .catch(error => {
            console.error("Error loading lost NIC requests:", error);
        });

    // Helper: Update status on server
    function updateRequestStatus(id, status) {
        // NOTE: I assume a status endpoint exists. If your backend expects a different path
        // (e.g., PUT /api/lost-nic/{id} with a full object), we can adapt this easily.
        return fetch(`/api/lost-nic/${id}/status`, {
            method: 'PUT',
            headers: authHeaders({ 'Content-Type': 'application/json' }),
            body: JSON.stringify({ status })
        }).then(async res => {
            if (!res.ok) {
                const txt = await res.text().catch(()=>null);
                throw new Error(txt || `Status update failed (${res.status})`);
            }
            return res.json().catch(()=>null);
        });
    }

    // Modal preview functions
    const modal = document.getElementById('filePreviewModal');
    const previewFrame = document.getElementById('previewFrame');
    const modalCloseBtn = document.getElementById('modalCloseBtn');
    const modalOverlay = document.querySelector('#filePreviewModal .modal-overlay');

    let previewObjectUrl = null;

    async function openPreview(url) {
        if (previewObjectUrl) {
            URL.revokeObjectURL(previewObjectUrl);
            previewObjectUrl = null;
        }
        if (!modal || !previewFrame) {
            const response = await fetch(url, { headers: authHeaders() });
            if (!response.ok) {
                alert('Failed to load file preview');
                return;
            }
            previewObjectUrl = URL.createObjectURL(await response.blob());
            window.open(previewObjectUrl, '_blank', 'noopener');
            return;
        }
        try {
            const response = await fetch(url, { headers: authHeaders() });
            if (!response.ok) throw new Error('Failed to load file preview');
            previewObjectUrl = URL.createObjectURL(await response.blob());
            previewFrame.src = previewObjectUrl;
            modal.style.display = 'flex';
            document.body.style.overflow = 'hidden';
        } catch (error) {
            console.error(error);
            alert('Failed to load file preview');
        }
    }

    function closePreview() {
        if (!modal || !previewFrame) return;
        modal.style.display = 'none';
        // clear src to stop loading/playing
        previewFrame.src = '';
        if (previewObjectUrl) {
            URL.revokeObjectURL(previewObjectUrl);
            previewObjectUrl = null;
        }
        document.body.style.overflow = '';
    }

    if (modalCloseBtn) modalCloseBtn.addEventListener('click', closePreview);
    if (modalOverlay) modalOverlay.addEventListener('click', closePreview);
    // close on escape
    document.addEventListener('keydown', (e) => {
        if (e.key === 'Escape') closePreview();
    });

    function setRowStatus(row, status) {
        const cell = row.querySelector('.status-cell');
        if (!cell) return;
        const s = normalizeStatus(status);
        cell.textContent = formatStatusLabel(s);
        cell.classList.remove('status-approved','status-rejected','status-pending','status-processing','status-delivered');
        cell.classList.add(getStatusClass(s));
    }

    function normalizeStatus(status) {
        const normalized = String(status || 'PENDING').trim().toUpperCase().replace(/\s+/g, '_');
        return NIC_STATUSES.includes(normalized) ? normalized : 'PENDING';
    }

    function getStatusClass(status) {
        switch (normalizeStatus(status)) {
            case 'APPROVED': return 'status-approved';
            case 'REJECTED': return 'status-rejected';
            case 'PROCESSING': return 'status-processing';
            case 'DELIVERED': return 'status-delivered';
            default: return 'status-pending';
        }
    }

    function formatStatusLabel(status) {
        return normalizeStatus(status).replace(/_/g, ' ');
    }

    function setButtonsDisabled(row, disabled) {
        const buttons = row.querySelectorAll('button');
        buttons.forEach(b => b.disabled = disabled);
    }

    // Helper to escape HTML when inserting into cells
    function escapeHtml(str) {
        if (!str) return '';
        return String(str).replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');
    }

});
