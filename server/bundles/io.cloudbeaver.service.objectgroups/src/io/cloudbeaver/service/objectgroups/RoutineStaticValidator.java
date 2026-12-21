/*
 * DBeaver - Universal Database Manager
 * Copyright (C) 2010-2026 DBeaver Corp and others
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.cloudbeaver.service.objectgroups;

import org.jkiss.code.NotNull;
import org.jkiss.code.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Static lexical and structural validator for REQ-004 V1.2 routine checks.
 * Covers PostgreSQL and GaussDB/openGauss sql/plpgsql definitions without executing DDL.
 * Reports checkLevel = STATIC_LEXICAL_STRUCTURAL and never claims isolated compilation success.
 */
public final class RoutineStaticValidator {

    public static final String CHECK_LEVEL = "STATIC_LEXICAL_STRUCTURAL";
    private static final Set<String> SUPPORTED_LANGUAGES = Set.of("plpgsql", "sql");

    public enum Status {
        PASSED,
        FAILED,
        WARNING,
        SKIPPED,
        UNVERIFIABLE
    }

    public record ValidationResult(
        @NotNull String objectId,
        @NotNull Status status,
        @NotNull String checkLevel,
        @NotNull String language,
        @Nullable Integer line,
        @Nullable Integer column,
        @NotNull String message
    ) {}

    public record ValidationSummary(
        int passedCount,
        int failedCount,
        int warningCount,
        int skippedCount,
        int unverifiableCount
    ) {}

    private record Pos(int line, int column) {}

    private record Frame(@NotNull String kind, @NotNull Pos pos) {}

    private record Token(@NotNull String upper, @NotNull Pos pos) {}

    private RoutineStaticValidator() {
    }

    @NotNull
    public static ValidationSummary summarize(@NotNull List<ValidationResult> results) {
        int passed = 0;
        int failed = 0;
        int warning = 0;
        int skipped = 0;
        int unverifiable = 0;
        for (ValidationResult result : results) {
            switch (result.status()) {
                case PASSED -> passed++;
                case FAILED -> failed++;
                case WARNING -> warning++;
                case SKIPPED -> skipped++;
                case UNVERIFIABLE -> unverifiable++;
            }
        }
        return new ValidationSummary(passed, failed, warning, skipped, unverifiable);
    }

    @NotNull
    public static ValidationResult validate(
        @NotNull String objectId,
        @Nullable String language,
        @Nullable String definition,
        @Nullable String readError
    ) {
        String lang = language == null ? "unknown" : language.strip().toLowerCase(Locale.ROOT);
        if (readError != null) {
            return new ValidationResult(objectId, Status.SKIPPED, CHECK_LEVEL, lang, null, null, readError);
        }
        if (definition == null || definition.isBlank()) {
            return new ValidationResult(objectId, Status.SKIPPED, CHECK_LEVEL, lang, null, null, "Empty definition");
        }
        if (!SUPPORTED_LANGUAGES.contains(lang)) {
            return new ValidationResult(
                objectId,
                Status.UNVERIFIABLE,
                CHECK_LEVEL,
                lang,
                null,
                null,
                "Unsupported procedural language: " + lang
            );
        }

        // 1. Lexical scan: quotes, identifiers, comments, dollar-quoted bodies, and parentheses.
        LexicalOutcome lex = scanLexical(definition);
        if (lex.error != null) {
            return new ValidationResult(
                objectId,
                Status.FAILED,
                CHECK_LEVEL,
                lang,
                lex.errorPos.line(),
                lex.errorPos.column(),
                lex.error
            );
        }

        // 2. Basic DDL header check.
        String upperHeader = lex.outerTextUpper;
        if (!upperHeader.contains("CREATE") || (!upperHeader.contains("FUNCTION") && !upperHeader.contains("PROCEDURE"))) {
            return new ValidationResult(
                objectId,
                Status.FAILED,
                CHECK_LEVEL,
                lang,
                1,
                1,
                "Missing CREATE FUNCTION/PROCEDURE header"
            );
        }

        // 3. Structural PL/pgSQL body verification.
        boolean warningDoubleSemi = definition.stripTrailing().endsWith(";;");
        if ("plpgsql".equals(lang) && lex.bodyText != null) {
            ValidationResult bodyIssue = checkPlpgsqlBody(objectId, lang, lex.bodyText, lex.bodyStartPos);
            if (bodyIssue != null) {
                return bodyIssue;
            }
        }

        if (warningDoubleSemi) {
            return new ValidationResult(
                objectId,
                Status.WARNING,
                CHECK_LEVEL,
                lang,
                null,
                null,
                "Double trailing semicolon detected"
            );
        }

        return new ValidationResult(
            objectId,
            Status.PASSED,
            CHECK_LEVEL,
            lang,
            null,
            null,
            "Static lexical and structural checks passed"
        );
    }

    private static final class LexicalOutcome {
        String error;
        Pos errorPos;
        String outerTextUpper;
        String bodyText;
        Pos bodyStartPos;
    }

    @NotNull
    private static LexicalOutcome scanLexical(@NotNull String sql) {
        LexicalOutcome out = new LexicalOutcome();
        StringBuilder outer = new StringBuilder(sql.length());
        Deque<Pos> parens = new ArrayDeque<>();
        int line = 1;
        int col = 1;
        int i = 0;
        int n = sql.length();

        while (i < n) {
            char ch = sql.charAt(i);
            char next = i + 1 < n ? sql.charAt(i + 1) : '\0';

            if (ch == '\n') {
                outer.append(' ');
                line++;
                col = 1;
                i++;
                continue;
            }

            // Line comment --
            if (ch == '-' && next == '-') {
                while (i < n && sql.charAt(i) != '\n') {
                    i++;
                    col++;
                }
                continue;
            }

            // Nested block comment /* ... */
            if (ch == '/' && next == '*') {
                Pos openPos = new Pos(line, col);
                int depth = 1;
                i += 2;
                col += 2;
                while (i < n && depth > 0) {
                    char c = sql.charAt(i);
                    char nx = i + 1 < n ? sql.charAt(i + 1) : '\0';
                    if (c == '\n') {
                        line++;
                        col = 1;
                        i++;
                    } else if (c == '/' && nx == '*') {
                        depth++;
                        i += 2;
                        col += 2;
                    } else if (c == '*' && nx == '/') {
                        depth--;
                        i += 2;
                        col += 2;
                    } else {
                        i++;
                        col++;
                    }
                }
                if (depth > 0) {
                    out.error = "Unclosed block comment";
                    out.errorPos = openPos;
                    return out;
                }
                outer.append(' ');
                continue;
            }

            // Single-quoted string literal
            if (ch == '\'') {
                Pos openPos = new Pos(line, col);
                i++;
                col++;
                boolean closed = false;
                while (i < n) {
                    char c = sql.charAt(i);
                    if (c == '\n') {
                        line++;
                        col = 1;
                        i++;
                    } else if (c == '\'') {
                        if (i + 1 < n && sql.charAt(i + 1) == '\'') {
                            i += 2;
                            col += 2;
                        } else {
                            i++;
                            col++;
                            closed = true;
                            break;
                        }
                    } else {
                        i++;
                        col++;
                    }
                }
                if (!closed) {
                    out.error = "Unclosed string literal";
                    out.errorPos = openPos;
                    return out;
                }
                outer.append(' ');
                continue;
            }

            // Double-quoted identifier
            if (ch == '"') {
                Pos openPos = new Pos(line, col);
                i++;
                col++;
                boolean closed = false;
                while (i < n) {
                    char c = sql.charAt(i);
                    if (c == '\n') {
                        line++;
                        col = 1;
                        i++;
                    } else if (c == '"') {
                        if (i + 1 < n && sql.charAt(i + 1) == '"') {
                            i += 2;
                            col += 2;
                        } else {
                            i++;
                            col++;
                            closed = true;
                            break;
                        }
                    } else {
                        i++;
                        col++;
                    }
                }
                if (!closed) {
                    out.error = "Unclosed quoted identifier";
                    out.errorPos = openPos;
                    return out;
                }
                outer.append(' ');
                continue;
            }

            // Dollar-quoted body $tag$ ... $tag$
            if (ch == '$') {
                String tag = tryReadDollarTag(sql, i);
                if (tag != null) {
                    Pos openPos = new Pos(line, col);
                    int bodyStart = i + tag.length();
                    int closeIdx = sql.indexOf(tag, bodyStart);
                    if (closeIdx < 0) {
                        out.error = "Unclosed dollar-quoted body " + tag;
                        out.errorPos = openPos;
                        return out;
                    }
                    Pos bodyPos = new Pos(line, col + tag.length());
                    if (out.bodyText == null) {
                        out.bodyText = sql.substring(bodyStart, closeIdx);
                        out.bodyStartPos = bodyPos;
                    }
                    // Advance line/col across body + closing tag
                    int endIdx = closeIdx + tag.length();
                    for (int k = i; k < endIdx; k++) {
                        if (sql.charAt(k) == '\n') {
                            line++;
                            col = 1;
                        } else {
                            col++;
                        }
                    }
                    i = endIdx;
                    outer.append(' ');
                    continue;
                }
            }

            if (ch == '(') {
                parens.push(new Pos(line, col));
            } else if (ch == ')') {
                if (parens.isEmpty()) {
                    out.error = "Unexpected closing parenthesis";
                    out.errorPos = new Pos(line, col);
                    return out;
                }
                parens.pop();
            }

            outer.append(Character.toUpperCase(ch));
            i++;
            col++;
        }

        if (!parens.isEmpty()) {
            Pos open = parens.peek();
            out.error = "Unclosed opening parenthesis";
            out.errorPos = open;
            return out;
        }

        out.outerTextUpper = outer.toString();
        return out;
    }

    @Nullable
    private static ValidationResult checkPlpgsqlBody(
        @NotNull String objectId,
        @NotNull String lang,
        @NotNull String body,
        @NotNull Pos startPos
    ) {
        List<Token> tokens = tokenizeSqlWords(body, startPos);
        Deque<Frame> stack = new ArrayDeque<>();
        Pos dynamicSqlPos = null;

        for (int i = 0; i < tokens.size(); i++) {
            Token tok = tokens.get(i);
            String w = tok.upper();
            String next = i + 1 < tokens.size() ? tokens.get(i + 1).upper() : "";
            String prev = i > 0 ? tokens.get(i - 1).upper() : "";

            if ("EXECUTE".equals(w) && dynamicSqlPos == null) {
                dynamicSqlPos = tok.pos();
            }

            if ("BEGIN".equals(w)) {
                stack.push(new Frame("BEGIN", tok.pos()));
            } else if ("IF".equals(w) && !"END".equals(prev) && !"EXIT".equals(prev) && !"CONTINUE".equals(prev)) {
                stack.push(new Frame("IF", tok.pos()));
            } else if ("LOOP".equals(w) && !"END".equals(prev)) {
                stack.push(new Frame("LOOP", tok.pos()));
            } else if ("CASE".equals(w) && !"END".equals(prev)) {
                stack.push(new Frame("CASE", tok.pos()));
            } else if ("END".equals(w)) {
                if ("IF".equals(next)) {
                    if (stack.isEmpty() || !"IF".equals(stack.peek().kind())) {
                        return new ValidationResult(objectId, Status.FAILED, CHECK_LEVEL, lang, tok.pos().line(), tok.pos().column(), "Unexpected END IF");
                    }
                    stack.pop();
                    i++;
                } else if ("LOOP".equals(next)) {
                    if (stack.isEmpty() || !"LOOP".equals(stack.peek().kind())) {
                        return new ValidationResult(objectId, Status.FAILED, CHECK_LEVEL, lang, tok.pos().line(), tok.pos().column(), "Unexpected END LOOP");
                    }
                    stack.pop();
                    i++;
                } else if ("CASE".equals(next)) {
                    if (stack.isEmpty() || !"CASE".equals(stack.peek().kind())) {
                        return new ValidationResult(objectId, Status.FAILED, CHECK_LEVEL, lang, tok.pos().line(), tok.pos().column(), "Unexpected END CASE");
                    }
                    stack.pop();
                    i++;
                } else {
                    if (stack.isEmpty() || (!"BEGIN".equals(stack.peek().kind()) && !"CASE".equals(stack.peek().kind()))) {
                        return new ValidationResult(objectId, Status.FAILED, CHECK_LEVEL, lang, tok.pos().line(), tok.pos().column(), "Unexpected END");
                    }
                    stack.pop();
                }
            }
        }

        if (!stack.isEmpty()) {
            Frame unclosed = stack.peek();
            return new ValidationResult(
                objectId,
                Status.FAILED,
                CHECK_LEVEL,
                lang,
                unclosed.pos().line(),
                unclosed.pos().column(),
                "Unclosed " + unclosed.kind() + " block"
            );
        }

        if (dynamicSqlPos != null) {
            return new ValidationResult(
                objectId,
                Status.UNVERIFIABLE,
                CHECK_LEVEL,
                lang,
                dynamicSqlPos.line(),
                dynamicSqlPos.column(),
                "Dynamic SQL (EXECUTE) detected; runtime statements cannot be statically verified"
            );
        }

        return null;
    }

    @NotNull
    private static List<Token> tokenizeSqlWords(@NotNull String text, @NotNull Pos startPos) {
        List<Token> tokens = new ArrayList<>();
        int line = startPos.line();
        int col = startPos.column();
        int i = 0;
        int n = text.length();

        while (i < n) {
            char c = text.charAt(i);
            char nx = i + 1 < n ? text.charAt(i + 1) : '\0';
            if (c == '\n') {
                line++;
                col = 1;
                i++;
            } else if (c == '-' && nx == '-') {
                while (i < n && text.charAt(i) != '\n') {
                    i++;
                    col++;
                }
            } else if (c == '/' && nx == '*') {
                int depth = 1;
                i += 2;
                col += 2;
                while (i < n && depth > 0) {
                    char cc = text.charAt(i);
                    char cn = i + 1 < n ? text.charAt(i + 1) : '\0';
                    if (cc == '\n') {
                        line++;
                        col = 1;
                        i++;
                    } else if (cc == '/' && cn == '*') {
                        depth++;
                        i += 2;
                        col += 2;
                    } else if (cc == '*' && cn == '/') {
                        depth--;
                        i += 2;
                        col += 2;
                    } else {
                        i++;
                        col++;
                    }
                }
            } else if (c == '\'' || c == '"') {
                char q = c;
                i++;
                col++;
                while (i < n) {
                    char cc = text.charAt(i);
                    if (cc == '\n') {
                        line++;
                        col = 1;
                        i++;
                    } else if (cc == q) {
                        if (i + 1 < n && text.charAt(i + 1) == q) {
                            i += 2;
                            col += 2;
                        } else {
                            i++;
                            col++;
                            break;
                        }
                    } else {
                        i++;
                        col++;
                    }
                }
            } else if (Character.isLetter(c) || c == '_') {
                Pos pos = new Pos(line, col);
                int start = i;
                while (i < n && (Character.isLetterOrDigit(text.charAt(i)) || text.charAt(i) == '_')) {
                    i++;
                    col++;
                }
                tokens.add(new Token(text.substring(start, i).toUpperCase(Locale.ROOT), pos));
            } else {
                i++;
                col++;
            }
        }
        return tokens;
    }

    @Nullable
    private static String tryReadDollarTag(@NotNull String sql, int start) {
        int n = sql.length();
        if (start + 1 < n && sql.charAt(start + 1) == '$') {
            return "$$";
        }
        if (start + 1 >= n) {
            return null;
        }
        char first = sql.charAt(start + 1);
        if (!Character.isLetter(first) && first != '_') {
            return null;
        }
        int j = start + 2;
        while (j < n && (Character.isLetterOrDigit(sql.charAt(j)) || sql.charAt(j) == '_')) {
            j++;
        }
        if (j < n && sql.charAt(j) == '$') {
            return sql.substring(start, j + 1);
        }
        return null;
    }
}
