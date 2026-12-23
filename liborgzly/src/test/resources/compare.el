;;; compare.el --- compare ReOrgz with Emacs -*- lexical-binding: t; -*-
;; Reads each case file, does what its first line asks, and writes what Emacs gives.
(require 'org)
(require 'org-archive)
(setq org-log-done 'time org-log-repeat 'time org-log-into-drawer t make-backup-files nil
      org-adapt-indentation nil org-archive-subtree-add-inherited-tags nil create-lockfiles nil
      org-loop-over-headlines-in-active-region nil)
;; Emacs asks before it moves a date many steps.
(fset 'y-or-n-p (lambda (&rest _) t))

(defun describe-entries ()
  (let (rows)
    (org-map-entries
     (lambda ()
       (let ((c (org-heading-components)))
         (push (mapconcat
                (lambda (x) (format "%s" (or x "")))
                (list (nth 0 c) (nth 2 c) (if (nth 3 c) (char-to-string (nth 3 c)) "")
                      (string-trim (or (nth 4 c) ""))
                      (nth 5 c)
                      (org-entry-get nil "SCHEDULED") (org-entry-get nil "DEADLINE") (org-entry-get nil "NOTE"))
                "\t")
               rows))))
    (mapconcat #'identity (nreverse rows) "\n")))

(dolist (file (directory-files (car command-line-args-left) t "\\.case\\'"))
  (with-temp-buffer
    (insert-file-contents file)
    (let* ((line (split-string (buffer-substring (point-min) (line-end-position)) "\t"))
           (what (nth 0 line)) (out (concat (file-name-sans-extension file) ".out")))
      (delete-region (point-min) (1+ (line-end-position)))
      (let ((org-inhibit-startup t) (inhibit-message t)) (org-mode))
      (goto-char (point-min))
      (cond
       ((equal what "parse") (let ((r (describe-entries))) (erase-buffer) (insert r)))
       ((equal what "done")
        (org-next-visible-heading (if (org-at-heading-p) 0 1))
        (org-todo "DONE")
        (when (memq 'org-add-log-note post-command-hook) (org-add-log-note))))
      (let ((coding-system-for-write 'utf-8)) (write-region (point-min) (point-max) out nil 'quiet)))))
