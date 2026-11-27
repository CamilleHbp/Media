#pragma once
#include <array>
#include <memory>
#include <stdexcept>
#include <string>
#include <fileref.h>
#include <tpropertymap.h>
#include <mpegfile.h>
#include <id3v2framefactory.h>
#include <flacfile.h>
#include <vorbisfile.h>
#include <opusfile.h>
#include <mp4file.h>
#include <aifffile.h>
#include <mp4itemfactory.h>
#include <textidentificationframe.h>

namespace PodciniTags {
using Fields = std::array<TagLib::StringList, 10>;
inline constexpr const char *keys[] = {"GENRE", "MOOD", "TAGS", "PODCINI_PATHS", "TITLE", "ARTIST", "ALBUM", "ALBUMARTIST", "TRACKNUMBER", "DISCNUMBER"};

inline void validate(const TagLib::FileRef &file) {
    if(file.isNull() || !file.file()->isValid()) throw std::runtime_error("Invalid audio file");
    if(auto mp4 = dynamic_cast<TagLib::MP4::File *>(file.file())) {
        if(!mp4->audioProperties() || mp4->audioProperties()->isEncrypted())
            throw std::runtime_error("Protected or invalid MP4 audio");
    } else if(!dynamic_cast<TagLib::MPEG::File *>(file.file()) &&
              !dynamic_cast<TagLib::RIFF::AIFF::File *>(file.file()) &&
              !dynamic_cast<TagLib::FLAC::File *>(file.file()) &&
              !dynamic_cast<TagLib::Ogg::Vorbis::File *>(file.file()) &&
              !dynamic_cast<TagLib::Ogg::Opus::File *>(file.file()))
        throw std::runtime_error("Unsupported audio container");
}

inline Fields read(const std::string &path) {
    TagLib::FileRef file(path.c_str(), true, TagLib::AudioProperties::Fast);
    validate(file);
    const auto properties = file.file()->properties();
    Fields result;
    for(size_t i = 0; i < result.size(); ++i) result[i] = properties.value(keys[i]);
    return result;
}

inline void write(const std::string &path, const Fields &fields) {
    TagLib::ID3v2::FrameFactory::instance()->setDefaultTextEncoding(TagLib::String::UTF8);
    TagLib::FileRef file(path.c_str(), true, TagLib::AudioProperties::Fast);
    validate(file);
    const auto before = file.file()->properties();
    auto mp3 = dynamic_cast<TagLib::MPEG::File *>(file.file());
    auto aiff = dynamic_cast<TagLib::RIFF::AIFF::File *>(file.file());
    auto mp4 = dynamic_cast<TagLib::MP4::File *>(file.file());
    auto id3 = mp3 ? mp3->ID3v2Tag(true) : aiff ? aiff->tag() : nullptr;
    auto properties = before;
    TagLib::StringList changedAtoms;
    bool changed = false;
    for(size_t i = 0; i < fields.size(); ++i) {
        if(fields[i] == before.value(keys[i])) continue;
        changed = true;
        if(id3) {
            auto factory = TagLib::ID3v2::FrameFactory::instance();
            std::unique_ptr<TagLib::ID3v2::Frame> replacement(
                factory->createFrameForProperty(keys[i], fields[i]));
            if(!replacement) throw std::runtime_error("Unsupported ID3 field");
            const auto frames = id3->frameList(replacement->frameID());
            for(auto frame : frames) {
                if(replacement->frameID() == "TXXX") {
                    auto user = dynamic_cast<TagLib::ID3v2::UserTextIdentificationFrame *>(frame);
                    if(!user || user->description().upper() != keys[i]) continue;
                }
                id3->removeFrame(frame);
            }
            if(!fields[i].isEmpty()) id3->addFrame(replacement.release());
        } else if(mp4) {
            auto factory = TagLib::MP4::ItemFactory::instance();
            if(fields[i].isEmpty()) {
                const TagLib::String name(factory->nameForPropertyKey(keys[i]), TagLib::String::Latin1);
                mp4->tag()->removeItem(name);
                changedAtoms.append(name);
            }
            else {
                auto [name, item] = factory->itemFromProperty(keys[i], fields[i]);
                if(!item.isValid()) throw std::runtime_error("Unsupported MP4 field");
                const TagLib::String atomName(name, TagLib::String::Latin1);
                mp4->tag()->setItem(atomName, item);
                changedAtoms.append(atomName);
            }
        } else {
            if(fields[i].isEmpty()) properties.erase(keys[i]);
            else properties.replace(keys[i], fields[i]);
        }
    }
    if(!changed) return;
    if(!id3 && !mp4 && !file.file()->setProperties(properties).isEmpty())
        throw std::runtime_error("Container rejected a tag field");
    const bool saved = mp3 ? mp3->save(TagLib::MPEG::File::ID3v2, TagLib::File::StripNone,
                                      TagLib::ID3v2::v4, TagLib::File::DoNotDuplicate)
                           : mp4 ? mp4->tag()->saveItems(changedAtoms) : file.save();
    if(!saved) throw std::runtime_error("Could not save metadata");
}
}
