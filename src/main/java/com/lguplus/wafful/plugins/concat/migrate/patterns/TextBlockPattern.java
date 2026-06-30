package com.lguplus.wafful.plugins.concat.migrate.patterns;

import java.util.ArrayList;
import java.util.List;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.expr.Expression;
import com.github.javaparser.ast.expr.MethodCallExpr;
import com.github.javaparser.ast.expr.StringLiteralExpr;

import com.lguplus.wafful.plugins.concat.migrate.ConcatChain;

/**
 * 패턴 3: {@code TEXT_BLOCK} — 텍스트 블록 + {@code formatted}(리터럴 비중 큰 SQL, §4.1).
 *
 * <p>정확한 런타임 문자열 재현(T-05)을 보장하기 위해 텍스트 블록 내용을 <b>단일 콘텐츠 라인</b>으로
 * 인코딩한다(개행/따옴표/공백을 escape). 이렇게 하면 텍스트 블록의 incidental-whitespace 제거나
 * trailing-newline 추가로 인한 문자열 변형을 피할 수 있다.
 *
 * <p>문자열 리터럴은 블록에 인라인, 그 외 피연산자(변수/숫자/char 등)는 {@code %s} 인자로 처리한다(R-04).
 * 인라인 리터럴에 {@code %}가 있으면 포맷 지정자와 충돌 위험이 있어 보류한다(SK-07, R-05).
 */
public final class TextBlockPattern implements ConversionPattern {

    @Override
    public PatternType type() {
        return PatternType.TEXT_BLOCK;
    }

    @Override
    public ConversionResult convert(ConcatChain chain, ConversionContext ctx) {
        StringBuilder template = new StringBuilder();
        List<Expression> formatArgs = new ArrayList<>();

        for (Expression op : chain.getOperands()) {
            if (op instanceof StringLiteralExpr) {
                String value = unescapeJava(((StringLiteralExpr) op).getValue());
                if (value.indexOf('%') >= 0) {
                    // SK-07: 인라인 리터럴에 % 존재 → format 지정자 충돌 위험으로 보류.
                    return ConversionResult.skipped("SK-07");
                }
                template.append(value);
            } else {
                // 변수/숫자/char 등은 %s 인자로 (R-04). %s + 임의 인자는 String.valueOf로 안전.
                template.append("%s");
                formatArgs.add(op.clone());
            }
        }

        String tbSource = "\"\"\"\n" + encodeSingleLine(template.toString()) + "\"\"\"";
        Expression textBlock = StaticJavaParser.parseExpression(tbSource);

        MethodCallExpr formatted = new MethodCallExpr(textBlock, "formatted");
        for (Expression a : formatArgs) {
            formatted.addArgument(a);
        }
        return ConversionResult.expression(PatternType.TEXT_BLOCK, formatted);
    }

    /**
     * 실제 문자열 값을 텍스트 블록의 단일 콘텐츠 라인으로 인코딩한다.
     * 개행/탭/따옴표/역슬래시를 escape하고, 선행/후행 공백은 {@code \s}로 보호하여
     * incidental-whitespace 제거와 trailing 공백 제거를 회피한다.
     */
    static String encodeSingleLine(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 8);
        int len = s.length();
        for (int i = 0; i < len; i++) {
            char c = s.charAt(i);
            boolean edge = (i == 0 || i == len - 1);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"':  sb.append("\\\""); break;  // """ 형성 방지 + 유효 escape
                case '\n': sb.append("\\n");  break;
                case '\r': sb.append("\\r");  break;
                case '\t': sb.append("\\t");  break;
                case ' ':
                    sb.append(edge ? "\\s" : " ");     // 가장자리 공백 보호
                    break;
                default:
                    sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Java 문자열 리터럴 escape를 실제 문자로 디코드(텍스트 블록 재인코딩을 위해). */
    static String unescapeJava(String raw) {
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            i++;
            if (i >= raw.length()) {
                sb.append('\\');
                break;
            }
            char n = raw.charAt(i);
            switch (n) {
                case 'n': sb.append('\n'); break;
                case 't': sb.append('\t'); break;
                case 'r': sb.append('\r'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 's': sb.append(' ');  break;
                case '0': sb.append('\0'); break;
                case '\'': sb.append('\''); break;
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case 'u':
                    if (i + 4 < raw.length()) {
                        String hex = raw.substring(i + 1, i + 5);
                        sb.append((char) Integer.parseInt(hex, 16));
                        i += 4;
                    } else {
                        sb.append('\\').append(n);
                    }
                    break;
                default:
                    sb.append('\\').append(n);
            }
        }
        return sb.toString();
    }
}
