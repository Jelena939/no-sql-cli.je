package se.studentprojekt.cli;

import java.util.*;
import java.util.regex.*;

/** Sentence-first chunking with an explicit, approximate tokenizer suitable for configuration and demo. */
final class Chunker {
    private static final Pattern SENTENCES = Pattern.compile("(?<=[.!?])\\s+|\\R+");
    private static final Pattern TOKENS = Pattern.compile("\\p{L}+(?:['’]\\p{L}+)*|\\p{N}+|[^\\s\\p{L}\\p{N}]");
    static List<String> split(String text, int target, int overlap) {
        List<String> sentences = new ArrayList<>();
        for (String part : SENTENCES.split(text.replace("\r", ""))) {
            String s = part.trim(); if (!s.isEmpty()) sentences.add(s);
        }
        List<String> out = new ArrayList<>(), current = new ArrayList<>(); int count=0;
        for (String sentence : sentences) {
            int n=count(sentence);
            if (n > target) {
                if (!current.isEmpty()) { out.add(String.join(" ", current)); current.clear(); count=0; }
                List<String> pieces=splitLongSentence(sentence,target);
                for(int i=0;i<pieces.size();i++) {
                    String p=pieces.get(i);
                    if(i==0 && !out.isEmpty() && overlap>0) p=appendOverlap(out.get(out.size()-1),p,overlap);
                    out.add(p);
                }
                continue;
            }
            if (count+n > target && !current.isEmpty()) {
                String previous=String.join(" ",current); out.add(previous);
                List<String> carry=tailSentences(current,overlap); current=new ArrayList<>(carry); count=count(String.join(" ",current));
            }
            current.add(sentence); count+=n;
        }
        if(!current.isEmpty()) out.add(String.join(" ",current));
        return out;
    }
    static int count(String s) { Matcher m=TOKENS.matcher(s); int n=0; while(m.find()) n++; return n; }
    private static List<String> tailSentences(List<String> sentences,int max) {
        LinkedList<String> tail=new LinkedList<>(); int n=0;
        for(int i=sentences.size()-1;i>=0;i--) { int k=count(sentences.get(i)); if(n+k>max && !tail.isEmpty()) break; tail.addFirst(sentences.get(i)); n+=k; if(n>=max) break; }
        return tail;
    }
    private static String appendOverlap(String prior,String next,int max) {
        List<String> t=tailSentences(Arrays.asList(SENTENCES.split(prior)),max);
        return t.isEmpty()?next:String.join(" ",t)+" "+next;
    }
    private static List<String> splitLongSentence(String sentence,int target) {
        List<String> words=new ArrayList<>(Arrays.asList(sentence.split("\\s+"))), pieces=new ArrayList<>();
        StringBuilder b=new StringBuilder(); int n=0;
        for(String word:words) { int k=count(word); if(n+k>target && b.length()>0) { pieces.add(b.toString()); b.setLength(0); n=0; }
            if(b.length()>0)b.append(' '); b.append(word); n+=k; }
        if(b.length()>0)pieces.add(b.toString()); return pieces;
    }
    private Chunker() { }
}
