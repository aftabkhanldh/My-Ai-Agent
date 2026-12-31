---
name: file-zip-builder
description: >-
  Build clean, deterministic ZIP archives with exact repository paths, safe entry validation, and conflict-free multi-part output.
  Use when packaging source files, skills, backups, or multi-part deliverables without corrupting the repository.
tags: [archive, packaging, files]
---

# File ZIP Builder

Use this skill when creating an archive from repository files or imported skill packs. The archive must be reproducible, safe to extract, and free of accidental absolute paths or conflicting entries.

## 1. Define the payload

- List the exact repository-relative files to include. Do not include the repository root as an extra path component unless the requested format requires it.
- Exclude `.git`, build output, caches, local properties, credentials, generated images, and unrelated user files.
- Check whether the requested deliverable is one archive or several parts. Keep each part's purpose and file list explicit.
- If a destination already exists, choose a new name instead of silently overwriting user work.

## 2. Validate paths before writing

- Convert archive paths to forward slashes and reject absolute paths, drive-qualified paths, NUL characters, and `..` segments.
- Normalize the source path and verify that it remains inside the intended source root.
- Reject duplicate archive entry names. For a requested rename, define a deterministic collision rule and report it.
- For ZIP import, inspect every entry before extracting anything. A safe-looking `SKILL.md` does not make an unsafe sibling entry safe.

## 3. Stream safely

- Read source files through bounded streams instead of loading an entire repository or large archive into memory.
- Set explicit limits for entry count, uncompressed bytes, and individual skill files appropriate to the device.
- On a 32-bit device with limited RAM, avoid `readBytes()` on unbounded input and avoid retaining all archive contents.
- Close streams and ZIP readers in `use` or `finally` blocks, including on failure.

## 4. Create a clean archive

- Use a staging directory when the output must contain a particular folder layout. Never move or rename repository files to make the archive look correct.
- Add directories only when needed; file entries should preserve their exact relative paths.
- Use a deterministic entry order and stable timestamps when reproducibility matters.
- Write to a temporary output file, verify it, and then move it to the requested destination.
- If an error occurs, delete only the temporary output and leave existing files untouched.

## 5. Multi-part packaging

- Give each part a unique, descriptive name and a manifest listing its exact contents.
- Split by a meaningful boundary such as source module, skill pack, or document section; do not split a file mid-way unless the format explicitly supports it.
- Check that parts do not contain duplicate paths with different contents.
- If parts must be extracted together, define an ordered extraction plan and detect collisions before extraction.

## 6. Verify the result

- List the archive and compare every entry with the intended manifest.
- Test extraction into an empty temporary directory and verify file sizes or hashes where practical.
- Confirm that no entry contains `..`, an absolute path, a drive letter, or an unexpected repository-root prefix.
- Reopen the archive after writing to detect truncation.
- Report the archive path, entry count, size, verification performed, and any omitted files.

## Completion checklist

- [ ] Exact source paths and exclusions were reviewed.
- [ ] Unsafe and duplicate entries were rejected before extraction or writing.
- [ ] Streams were bounded and closed.
- [ ] Multi-part names and manifests do not conflict.
- [ ] The final archive was listed and extraction-tested where feasible.
