# File uploads

**How it works.** Put `@AdminUpload` on a `String` field. A file goes to the upload endpoint, `POST {path}/uploads`, which checks it and stores it through the storage provider under a random name in `folder/yyyy/MM/`, and answers with the file's address. The form then saves that address in the field. The console shows the address; the file is served by `GET {path}/files/{storage}/{key}`.

**What is validated, in this order, before anything is stored** (UPL-1, UPL-2, UPL-2a, UPL-5):

1. a signed **upload ticket**, issued with the form page, valid for about 10 minutes, bound to the entity, the field and the largest size; an expired, tampered, foreign or malformed ticket is refused with 403. A ticket is not a session: the endpoint also needs the signed-in admin and the CSRF token (the `X-CSRF-TOKEN` header from script, or the hidden `_csrf` field of a plain form);
2. the **size**: the claimed size, and then the bytes that really arrive, against the lowest of the ticket's size, the field's `maxSize` and the storage's `max-size` (never above 100MB);
3. the **real type**, from the file's first bytes: PNG, JPEG, GIF, WebP or PDF. The file name and the `Content-Type` the browser sends are never believed: the declared type may be missing or `application/octet-stream`, and any other value must equal the real type;
4. the type must be in the field's `accept` list;
5. no **hidden markup**: a file that contains `<script`, `<html`, `<?php`, `<iframe`, `<svg` or `<!doctype html` anywhere (a polyglot) is refused;
6. the file is not empty.

SVG and HTML are never accepted in v0.1, even when listed in `accept`: they have no reliable signature and can carry script, and a field that lists a type the console cannot recognise does not start. Adding a type means adding a row to the signature table (`FileSignatures`) with a test.

**`@AdminUpload` options** (all optional):

| Option | Default | Meaning |
|---|---|---|
| `storage` | `"default"` | The storage, configured with `jpa.admin.storage.<name>.*` |
| `folder` | `""` | A sub-folder, such as `avatars` or `docs/invoices`: parts of letters, digits, `-` and `_`, at most 4 parts. Anything else stops startup |
| `accept` | `image/png`, `image/jpeg`, `image/gif`, `image/webp`, `application/pdf` | The accepted MIME types (only those five can be recognised) |
| `maxSize` | the storage's `max-size` | A size such as `512KB` or `2MB`; lowers the limit, never raises it |

**Startup rules** (UPL-8). Startup stops, with one list of the fields (or storages) and the reason, when: a field names a storage that is not configured; a storage has a type other than `local`; a field is not a `String`; a folder, an `accept` entry or a `maxSize` is wrong; or the folder of a storage that a field uses cannot be created or written to, is a file, or lies inside the web root. The defaults alone pass. A host with no upload field touches no disk. The absolute folder of each storage in use is logged once at INFO.

**Serving rules** (UPL-6, UPL-7). The console route needs the signed-in admin. Every answer carries `X-Content-Type-Options: nosniff` and `Content-Security-Policy: default-src 'none'; sandbox`; a success carries the content type detected from the file's first bytes; an image is shown inline and everything else (a PDF, or an HTML file that reached the folder some other way) is a download named by its stored name. Any path with `..`, an encoded dot or slash, a backslash, a `;`, a missing part or an unknown storage is the console's 404. With a `public-path`, the same files are served at that path with the same headers to everyone, and **the host's own security applies to that path** (with Spring Boot's default security the files still need the host's login unless the host permits the path).

**The host's multipart limits.** The console never changes `spring.servlet.multipart.*`. In Spring Boot 4.1 the defaults are `max-file-size` 1MB and `max-request-size` 10MB, below the console's 5MB default, and they apply first. To accept larger files raise both in the host (`max-file-size` and `max-request-size`). A file over the host's limit is answered with a plain message that names the two properties (HTTP 413); a startup WARN says when a field allows more than the host does. `spring.servlet.multipart.enabled=false` switches file uploads off for the whole application, the console's included. One limit: a plain form (no script) that is over the host's limit gets the server's own 413 page, because the limit is hit while the security chain is still reading the form; the script flow gets the console's message.

**The upload form**. An upload field is a section of the create and edit page with a label, a sentence that says what it takes ("Accepts PNG image, JPEG image, up to 2 MB."), the current file (a picture, or a link for a document), a file input and, with script, "Replace file" and "Remove file" buttons. It sits **after** the record form and **above** Save, because a file needs a form of its own and HTML does not allow a form inside a form; Save and Cancel belong to the record form through the `form` attribute. The record form holds only the hidden address of the file. What the page does:
- *With script* (`uploader.js`): choosing or dropping a file uploads it at once with a progress bar; the page is not reloaded and nothing typed is lost; the address goes into the hidden input and the preview changes; **Save is disabled while a file is on its way**; a finished upload, a replace and a remove count as unsaved changes. The browser checks the type and size only to say so early. The server decides again.
- *Without script* (option A): the section is a plain form with its own ticket and the CSRF token as hidden fields. "Upload file" sends the file, and the page is shown again with the new address in the field and a message. **That is a new page load, so text typed in the record form and not saved is lost**: the section says so, and the advice is to save first. The result waits in the visitor's own session (one entry per field, shown once, cleared at sign-out). The remove checkbox ("Remove the current file when the record is saved") works without script.
- *Saving*: a posted address is stored only if the field's own storage made it (its storage, its folder, a type the field takes, a file that is still there); otherwise that field alone shows "The file is not one this console uploaded. Upload it again." and nothing is saved. A blank value keeps the stored file; the remove marker clears the field; a new address replaces it. **The old file always stays on disk.**
- *Showing*: a list or a page shows a stored picture as a small thumbnail (the original file scaled by CSS, so a list of large pictures downloads them all), with the field's label as its alternative text; a document as a link; a file that is gone as the words "<label>: file not found"; anything that is not one of the console's own addresses, SVG included, as plain text. The detail page also shows the pictures in a strip. A duplicate never copies a file.
- *A ticket* is issued every time the form is shown and is good for ten minutes for that field only. If the form stays open longer, the upload says to open the form again.

## Clean up unused uploads

Replacing a file or removing its address keeps the original file on disk. Cleanup is manual. Back up the storage and database together before deleting files.

1. As the console administrator, open **Dashboard → Maintenance → Upload cleanup**. Choose **Scan for unused files**. Use **Refresh status** while the background job runs. A dry run never deletes files.
2. Review the storage names, relative keys and sizes. The console excludes unrecognized files and files created or modified within the past 24 hours. It protects references in mapped `@AdminUpload` fields, including fields hidden from the console and entities excluded from it.
3. Before confirming, pause uploads, record writes and filesystem changes across **all** applications and instances using this storage. Keep them paused until the result appears. The console coordinates its own saves within one instance. It cannot lock other applications, external filesystem writers or another database. Use a dedicated storage root. Do not run deletion when references exist outside the mapped upload fields.
4. Check the acknowledgement and choose **Delete** for the reviewed set. The confirmation is valid once, for ten minutes, in the same session and instance. A fresh scan replaces the previous preview. Restarting the application discards previews.
5. Refresh the status to see deleted, skipped and failed counts. Cleanup checks each file against current references and the reviewed identity, timestamps and size. A changed or missing file is skipped. A failed safety check can stop a batch after some files have been deleted. Review the outcome and scan again before retrying.

Only the built-in local provider supports cleanup. Keep roots distinct and free of links or junctions. Directory-relative deletion is used where the filesystem supports it. On Windows the provider rechecks the path immediately before removal, so exclusive access during maintenance is essential. Large scans can be expensive because each candidate needs additional database checks.

The default page is `GET /admin/uploads/cleanup`. The scan and confirmation use `POST /admin/uploads/cleanup/preview` and `POST /admin/uploads/cleanup/confirm`. All use the configured console path and require `ROLE_JPA_ADMIN`. Both POSTs require CSRF protection. No JavaScript is needed.

**Known limits.** One file per field. The browser scales original images with CSS. The check reads the whole file once, so a PDF that holds the plain text of a tag such as `<script` in an uncompressed stream is refused. A host entity whose console address is exactly `uploads` is not supported (the address belongs to the endpoint). Hibernate's own logging is the host's: with `org.hibernate.orm.jdbc.bind` at TRACE every value of an insert or update, the stored address included, is in Hibernate's log. Back up the storage folder with the database. The S3 provider is "not yet" (planned for v0.2); a host can write its own `StorageProvider` bean.
