package com.finrecon.core.ingest;

import com.finrecon.core.model.TabularData;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * Reads XML exports (ERP exports, ISO-20022-like statements) by finding the most frequently repeated element
 * whose children are leaves and treating each occurrence as a row. External entities are disabled (XXE-safe).
 */
public final class XmlRecordReader {

    private XmlRecordReader() {
    }

    public static TabularData read(byte[] bytes) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setExpandEntityReferences(false);
        f.setNamespaceAware(false);
        DocumentBuilder b = f.newDocumentBuilder();
        Document doc = b.parse(new ByteArrayInputStream(bytes));

        Map<String, Integer> counts = new HashMap<>();
        countRecordCandidates(doc.getDocumentElement(), counts);
        String recordTag = counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey).orElse(null);
        if (recordTag == null) {
            return new TabularData(List.of(), List.of(), 0, List.of());
        }
        NodeList nodes = doc.getElementsByTagName(recordTag);
        LinkedHashSet<String> headers = new LinkedHashSet<>();
        List<Map<String, String>> rows = new ArrayList<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            Map<String, String> row = new LinkedHashMap<>();
            flatten(el, "", row);
            headers.addAll(row.keySet());
            rows.add(row);
        }
        List<Map<String, String>> aligned = new ArrayList<>();
        for (Map<String, String> r : rows) {
            Map<String, String> m = new LinkedHashMap<>();
            for (String h : headers) {
                m.put(h, r.get(h));
            }
            aligned.add(m);
        }
        return new TabularData(new ArrayList<>(headers), aligned, 0, List.of());
    }

    private static void countRecordCandidates(Element el, Map<String, Integer> counts) {
        NodeList children = el.getChildNodes();
        int leafChildren = 0;
        for (int i = 0; i < children.getLength(); i++) {
            Node c = children.item(i);
            if (c instanceof Element ce) {
                if (hasNoElementChildren(ce)) {
                    leafChildren++;
                }
                countRecordCandidates(ce, counts);
            }
        }
        if (leafChildren >= 2 || el.getAttributes().getLength() >= 2) {
            counts.merge(el.getTagName(), 1, Integer::sum);
        }
    }

    private static void flatten(Element el, String prefix, Map<String, String> row) {
        NamedNodeMap attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            Node a = attrs.item(i);
            row.put(prefix + a.getNodeName(), a.getNodeValue());
        }
        NodeList children = el.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element c) {
                if (hasNoElementChildren(c)) {
                    row.put(prefix + c.getTagName(), c.getTextContent().trim());
                } else if (prefix.isEmpty()) {
                    flatten(c, c.getTagName() + " ", row); // one level of nesting: <Amount><Value>..</Value></Amount>
                }
            }
        }
    }

    private static boolean hasNoElementChildren(Element el) {
        NodeList ch = el.getChildNodes();
        for (int i = 0; i < ch.getLength(); i++) {
            if (ch.item(i) instanceof Element) {
                return false;
            }
        }
        return true;
    }
}
