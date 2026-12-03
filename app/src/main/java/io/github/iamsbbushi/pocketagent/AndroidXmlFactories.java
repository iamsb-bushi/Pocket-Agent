package io.github.iamsbbushi.pocketagent;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.SAXParserFactory;

/** Explicit providers for the two instrumented SDK XML helpers; no global settings. */
public final class AndroidXmlFactories {
    private AndroidXmlFactories() {}
    public static SAXParserFactory saxFactory() {
        return new org.apache.xerces.jaxp.SAXParserFactoryImpl();
    }
    public static DocumentBuilderFactory documentFactory() {
        return new org.apache.xerces.jaxp.DocumentBuilderFactoryImpl();
    }
}
